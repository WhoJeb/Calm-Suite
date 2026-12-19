# Voice search (app/.../data/voice): a small JNI layer over Vosk's C API. libvosk.so itself comes prebuilt in the
# com.alphacephei:vosk-android AAR; this library finds it with dlopen, so the app needs neither JNA nor its libffi
# trampolines (which want executable memory, denied by GrapheneOS's per-app exploit protection).
cmake_minimum_required(VERSION 3.22.1)
project(calmvosk C)

add_library(calmvosk SHARED calm_vosk_jni.c)
target_link_libraries(calmvosk PRIVATE log dl)
target_compile_options(calmvosk PRIVATE -Wall -Wextra -O2)
target_link_options(calmvosk PRIVATE -Wl,-z,max-page-size=16384)
