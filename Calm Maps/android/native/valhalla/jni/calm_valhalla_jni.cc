// Calm Maps' one native library: Valhalla 3.9.3 (route-file builder and router) behind a tiny JNI surface with JSON
// strings in and out (ADR 0005 decision 6, ADR 0007 decision 1). The Kotlin side is
// app/src/main/kotlin/app/calm/maps/data/routing/ValhallaNative.kt.
//
//   buildTiles(config, inputs[], from, to)  valhalla_build_tiles' stages from..to over the OSM extracts
//   applySpeedProfiles(config, profiles)    writes time-of-week speed profiles into the tiles' predicted-speed slots
//   open(config) -> handle                  a router over the config's mjolnir.tile_extract (routes.tar)
//   call(handle, action, request)           "route" or "trace_attributes": Valhalla's own JSON answer
//   close(handle)
//
// Every function answers JSON. Builder calls answer {"ok":true,...} or {"error":"..."}. A router call answers
// Valhalla's response, or an error envelope shaped like the HTTP service's ({"error_code":442,"error":"..."}), so the
// app reads offline and online answers with the same code.
#include <jni.h>

#include <valhalla/config.h>
#include <valhalla/baldr/graphconstants.h>
#include <valhalla/baldr/graphid.h>
#include <valhalla/baldr/graphreader.h>
#include <valhalla/baldr/graphtile.h>
#include <valhalla/baldr/predictedspeeds.h>
#include <valhalla/baldr/tilehierarchy.h>
#include <valhalla/exceptions.h>
#include <valhalla/mjolnir/graphtilebuilder.h>
#include <valhalla/mjolnir/util.h>
#include <valhalla/tyr/actor.h>

#include <boost/property_tree/json_parser.hpp>
#include <boost/property_tree/ptree.hpp>

#include <array>
#include <cmath>
#include <exception>
#include <map>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace bpt = boost::property_tree;
namespace vb = valhalla::baldr;
namespace vm = valhalla::mjolnir;

namespace {

std::string from_java(JNIEnv* env, jstring s) {
  if (!s)
    return {};
  const char* chars = env->GetStringUTFChars(s, nullptr);
  std::string out(chars ? chars : "");
  if (chars)
    env->ReleaseStringUTFChars(s, chars);
  return out;
}

jstring to_java(JNIEnv* env, const std::string& s) {
  return env->NewStringUTF(s.c_str());
}

std::string quote(const std::string& s) {
  std::string out = "\"";
  for (char c : s) {
    switch (c) {
      case '"':
        out += "\\\"";
        break;
      case '\\':
        out += "\\\\";
        break;
      case '\n':
        out += "\\n";
        break;
      case '\r':
      case '\t':
        out += ' ';
        break;
      default:
        if (static_cast<unsigned char>(c) >= 0x20)
          out += c;
    }
  }
  return out + "\"";
}

std::string error_json(const std::string& message) {
  return "{\"error\":" + quote(message) + "}";
}

bpt::ptree parse(const std::string& json) {
  bpt::ptree tree;
  std::istringstream in(json);
  bpt::read_json(in, tree);
  return tree;
}

vm::BuildStage stage(const std::string& name) {
  auto s = vm::string_to_buildstage(name);
  if (s == vm::BuildStage::kInvalid)
    throw std::runtime_error("Unknown build stage " + name);
  return s;
}

// ---------------------------------------------------------------- time-of-week speed profiles

// One profile: 2016 five-minute factors from Sunday 00:00 (Valhalla's predicted-speed week), applied to an edge's own
// speed. Built by the app from :core PeakHourProfile, so the native side knows no traffic rules of its own.
struct Profile {
  std::vector<float> factors;
};

struct Box {
  double west, south, east, north;
  bool contains(const valhalla::midgard::PointLL& p) const {
    return p.lng() >= west && p.lng() <= east && p.lat() >= south && p.lat() <= north;
  }
};

// The profile names the app sends, by Valhalla road class.
const char* class_key(vb::RoadClass rc) {
  switch (rc) {
    case vb::RoadClass::kMotorway:
      return "motorway";
    case vb::RoadClass::kTrunk:
    case vb::RoadClass::kPrimary:
    case vb::RoadClass::kSecondary:
      return "arterial";
    default:
      return "local";
  }
}

// {"profiles":{"motorway":[2016],"arterial":[2016],"local":[2016],"cbd":[2016]},"cbd":[[w,s,e,n],...]}
// A profile that's missing (or all 1.0) leaves those edges without predicted speeds: Valhalla then uses their
// ordinary speed at every hour.
std::string apply_speed_profiles(const std::string& config_json, const std::string& profiles_json) {
  auto config = parse(config_json);
  auto spec = parse(profiles_json);
  std::string tile_dir = config.get<std::string>("mjolnir.tile_dir");

  std::map<std::string, Profile> profiles;
  for (const auto& kv : spec.get_child("profiles")) {
    Profile p;
    for (const auto& v : kv.second)
      p.factors.push_back(v.second.get_value<float>());
    if (p.factors.size() != vb::kBucketsPerWeek)
      throw std::runtime_error("Profile " + kv.first + " needs " + std::to_string(vb::kBucketsPerWeek) +
                               " values, has " + std::to_string(p.factors.size()));
    bool flat = true;
    for (float f : p.factors)
      flat = flat && std::fabs(f - 1.0f) < 1e-4f;
    if (!flat)
      profiles.emplace(kv.first, std::move(p));
  }
  std::vector<Box> cbd;
  if (auto boxes = spec.get_child_optional("cbd")) {
    for (const auto& b : *boxes) {
      std::vector<double> v;
      for (const auto& x : b.second)
        v.push_back(x.second.get_value<double>());
      if (v.size() == 4)
        cbd.push_back({v[0], v[1], v[2], v[3]});
    }
  }

  // Edges share a handful of (profile, speed) pairs, so each compressed profile is made once.
  std::map<std::pair<std::string, uint32_t>, std::array<int16_t, vb::kCoefficientCount>> compressed;
  auto coefficients = [&](const std::string& key, const Profile& p, uint32_t speed) {
    auto found = compressed.find({key, speed});
    if (found != compressed.end())
      return found->second;
    std::vector<float> speeds(vb::kBucketsPerWeek);
    for (size_t i = 0; i < speeds.size(); ++i)
      speeds[i] = std::max(static_cast<float>(vb::kMinSpeedKph), speed * p.factors[i]);
    auto c = vb::compress_speed_buckets(speeds.data());
    compressed.emplace(std::make_pair(key, speed), c);
    return c;
  };

  auto mjolnir = config.get_child("mjolnir");
  mjolnir.erase("tile_extract");
  mjolnir.erase("traffic_extract");
  vb::GraphReader reader(mjolnir);

  size_t tiles = 0, edges = 0, with_profile = 0;
  for (const auto& level : vb::TileHierarchy::levels()) {
    for (const auto& tile_id : reader.GetTileSet(level.level)) {
      vm::GraphTileBuilder builder(tile_dir, tile_id, false);
      const vb::GraphTile& tile = builder;
      const auto* header = tile.header();
      const auto base = header->base_ll();
      const uint32_t edge_count = header->directededgecount();

      // Which profile each edge gets, by its road class and whether its start node is in a CBD.
      std::vector<const std::pair<const std::string, Profile>*> chosen(edge_count, nullptr);
      for (uint32_t n = 0; n < header->nodecount(); ++n) {
        const auto* node = tile.node(n);
        bool in_cbd = false;
        if (!cbd.empty()) {
          const auto ll = node->latlng(base);
          for (const auto& box : cbd)
            in_cbd = in_cbd || box.contains(ll);
        }
        for (uint32_t e = node->edge_index(); e < node->edge_index() + node->edge_count() && e < edge_count; ++e) {
          const auto* edge = tile.directededge(e);
          if (!(edge->forwardaccess() & vb::kAutoAccess) || edge->speed() == 0)
            continue;
          auto found = profiles.end();
          if (in_cbd)
            found = profiles.find("cbd");
          if (found == profiles.end())
            found = profiles.find(class_key(edge->classification()));
          if (found != profiles.end())
            chosen[e] = &*found;
        }
      }

      size_t count = 0;
      for (auto* c : chosen)
        count += c != nullptr;
      edges += edge_count;
      ++tiles;
      if (count == 0)
        continue;

      std::vector<vb::DirectedEdge> updated;
      updated.reserve(edge_count);
      for (uint32_t e = 0; e < edge_count; ++e) {
        vb::DirectedEdge& edge = builder.directededge(e);
        if (chosen[e]) {
          builder.AddPredictedSpeed(e, coefficients(chosen[e]->first, chosen[e]->second, edge.speed()), count);
          edge.set_has_predicted_speed(true);
          ++with_profile;
        }
        updated.emplace_back(edge);
      }
      builder.UpdatePredictedSpeeds(updated);
    }
  }
  // The tiles changed, so their build id is worked out again (as valhalla_add_predicted_traffic does).
  vm::set_tileset_build_id(tile_dir);

  return "{\"ok\":true,\"tiles\":" + std::to_string(tiles) + ",\"edges\":" + std::to_string(edges) +
         ",\"edgesWithProfile\":" + std::to_string(with_profile) +
         ",\"profiles\":" + std::to_string(compressed.size()) + "}";
}

// ---------------------------------------------------------------- the router

struct Router {
  std::mutex lock;
  std::unique_ptr<valhalla::tyr::actor_t> actor;
};

std::mutex routers_lock;
std::unordered_map<jlong, std::shared_ptr<Router>> routers;
jlong next_handle = 1;

std::shared_ptr<Router> router(jlong handle) {
  std::lock_guard<std::mutex> guard(routers_lock);
  auto found = routers.find(handle);
  return found == routers.end() ? nullptr : found->second;
}

std::string engine_error(unsigned code, unsigned http_code, const std::string& message) {
  return "{\"error_code\":" + std::to_string(code) + ",\"error\":" + quote(message) +
         ",\"status_code\":" + std::to_string(http_code) + "}";
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL Java_app_calm_maps_data_routing_ValhallaNative_version(JNIEnv* env, jobject) {
  return to_java(env, VALHALLA_VERSION);
}

JNIEXPORT jstring JNICALL Java_app_calm_maps_data_routing_ValhallaNative_buildTiles(JNIEnv* env,
                                                                                   jobject,
                                                                                   jstring config,
                                                                                   jobjectArray inputs,
                                                                                   jstring from,
                                                                                   jstring to) {
  try {
    auto tree = parse(from_java(env, config));
    std::vector<std::string> files;
    const jsize n = env->GetArrayLength(inputs);
    for (jsize i = 0; i < n; ++i) {
      auto item = static_cast<jstring>(env->GetObjectArrayElement(inputs, i));
      files.push_back(from_java(env, item));
      env->DeleteLocalRef(item);
    }
    bool ok = vm::build_tile_set(tree, files, stage(from_java(env, from)), stage(from_java(env, to)));
    return to_java(env, ok ? "{\"ok\":true}" : error_json("The route file build stopped with an error"));
  } catch (const std::exception& e) {
    return to_java(env, error_json(e.what()));
  } catch (...) {
    return to_java(env, error_json("The route file build failed"));
  }
}

JNIEXPORT jstring JNICALL Java_app_calm_maps_data_routing_ValhallaNative_applySpeedProfiles(JNIEnv* env,
                                                                                           jobject,
                                                                                           jstring config,
                                                                                           jstring profiles) {
  try {
    return to_java(env, apply_speed_profiles(from_java(env, config), from_java(env, profiles)));
  } catch (const std::exception& e) {
    return to_java(env, error_json(e.what()));
  } catch (...) {
    return to_java(env, error_json("Writing the speed profiles failed"));
  }
}

JNIEXPORT jlong JNICALL Java_app_calm_maps_data_routing_ValhallaNative_open(JNIEnv* env,
                                                                          jobject,
                                                                          jstring config) {
  try {
    auto r = std::make_shared<Router>();
    r->actor = std::make_unique<valhalla::tyr::actor_t>(parse(from_java(env, config)), true);
    std::lock_guard<std::mutex> guard(routers_lock);
    jlong handle = next_handle++;
    routers.emplace(handle, r);
    return handle;
  } catch (...) {
    return 0;
  }
}

JNIEXPORT jstring JNICALL Java_app_calm_maps_data_routing_ValhallaNative_call(JNIEnv* env,
                                                                            jobject,
                                                                            jlong handle,
                                                                            jstring action,
                                                                            jstring request) {
  auto r = router(handle);
  if (!r)
    return to_java(env, engine_error(0, 500, "The offline router isn't open"));
  const std::string what = from_java(env, action);
  const std::string body = from_java(env, request);
  std::lock_guard<std::mutex> guard(r->lock);
  try {
    if (what == "route")
      return to_java(env, r->actor->route(body));
    if (what == "trace_attributes")
      return to_java(env, r->actor->trace_attributes(body));
    return to_java(env, engine_error(0, 400, "Unknown action " + what));
  } catch (const valhalla::valhalla_exception_t& e) {
    r->actor->cleanup();
    return to_java(env, engine_error(e.code, e.http_code, e.message));
  } catch (const std::exception& e) {
    r->actor->cleanup();
    return to_java(env, engine_error(0, 500, e.what()));
  } catch (...) {
    r->actor->cleanup();
    return to_java(env, engine_error(0, 500, "The offline router failed"));
  }
}

JNIEXPORT void JNICALL Java_app_calm_maps_data_routing_ValhallaNative_close(JNIEnv*, jobject, jlong handle) {
  std::shared_ptr<Router> r;
  {
    std::lock_guard<std::mutex> guard(routers_lock);
    auto found = routers.find(handle);
    if (found == routers.end())
      return;
    r = found->second;
    routers.erase(found);
  }
  std::lock_guard<std::mutex> guard(r->lock);
  r->actor.reset();
}

} // extern "C"
