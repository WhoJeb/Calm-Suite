//! Link preview cards ("bookmark" blocks, spec §5): fetched HERE, on the Mac
//! that pasted the link — never by the server, which makes no outbound calls.
//!
//! [`fetch`] downloads the start of the page (at most 512 KB, 8 seconds) and
//! [`parse`] reads the usual tags: Open Graph (`og:title`, `og:description`,
//! `og:image`, `og:site_name`), Twitter cards, then `<title>` and
//! `<meta name="description">`. No HTML library: we only need a handful of
//! tags from the `<head>`, and a small hand-written scanner is easy to test.

use std::time::Duration;

use futures_util::StreamExt;
use serde::Serialize;

use crate::error::{AppError, AppResult};

const MAX_BYTES: usize = 512 * 1024;

/// The block's `attrs` (spec §5: `url`, `title`, `description`, `image_url`, `site`).
#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Bookmark {
    pub url: String,
    pub title: Option<String>,
    pub description: Option<String>,
    pub image_url: Option<String>,
    pub site: Option<String>,
}

/// Only plain web links are fetched.
pub fn check_url(url: &str) -> AppResult<reqwest::Url> {
    let u = reqwest::Url::parse(url.trim()).map_err(|_| AppError::Invalid(format!("not a web address: {url}")))?;
    if !matches!(u.scheme(), "http" | "https") || u.host_str().is_none() {
        return Err(AppError::Invalid(format!("not a web address: {url}")));
    }
    Ok(u)
}

pub async fn fetch(url: &str) -> AppResult<Bookmark> {
    let u = check_url(url)?;
    let http = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(5))
        .timeout(Duration::from_secs(8))
        .user_agent("Mozilla/5.0 (Macintosh) CalmNotes link preview")
        .build()
        .map_err(|e| AppError::Internal(e.to_string()))?;
    let resp = http.get(u.clone()).header("Accept", "text/html,*/*;q=0.5").send().await.map_err(|e| AppError::Network(format!("couldn't open the link: {e}")))?;
    if !resp.status().is_success() {
        return Err(AppError::Network(format!("the site answered {}", resp.status())));
    }
    let final_url = resp.url().clone();
    let is_html = resp.headers().get("content-type").and_then(|v| v.to_str().ok()).is_none_or(|c| c.contains("html"));
    if !is_html {
        return Ok(Bookmark { url: url.trim().into(), title: None, description: None, image_url: None, site: final_url.host_str().map(site_name) });
    }
    let mut body = Vec::new();
    let mut stream = resp.bytes_stream();
    while let Some(chunk) = stream.next().await {
        let chunk = chunk.map_err(|e| AppError::Network(e.to_string()))?;
        body.extend_from_slice(&chunk);
        if body.len() >= MAX_BYTES || contains(&body, b"</head>") {
            break;
        }
    }
    Ok(parse(url.trim(), final_url.as_str(), &String::from_utf8_lossy(&body)))
}

fn contains(hay: &[u8], needle: &[u8]) -> bool {
    hay.windows(needle.len()).any(|w| w.eq_ignore_ascii_case(needle))
}

fn site_name(host: &str) -> String {
    host.trim_start_matches("www.").to_string()
}

/// Read the preview out of an HTML page. `page_url` resolves relative image links.
pub fn parse(url: &str, page_url: &str, html: &str) -> Bookmark {
    let metas = meta_tags(html);
    let get = |keys: &[&str]| -> Option<String> {
        keys.iter().find_map(|k| metas.iter().find(|(n, _)| n.eq_ignore_ascii_case(k)).map(|(_, v)| v.clone())).filter(|v| !v.is_empty())
    };
    let title = get(&["og:title", "twitter:title"]).or_else(|| title_tag(html));
    let description = get(&["og:description", "twitter:description", "description"]);
    let image_url = get(&["og:image", "og:image:url", "twitter:image"]).and_then(|i| {
        let base = reqwest::Url::parse(page_url).ok()?;
        base.join(&i).ok().filter(|u| matches!(u.scheme(), "http" | "https")).map(|u| u.to_string())
    });
    let host = reqwest::Url::parse(page_url).ok().and_then(|u| u.host_str().map(site_name));
    let site = get(&["og:site_name", "application-name"]).or(host);
    Bookmark { url: url.into(), title: title.map(|t| clip(&t, 300)), description: description.map(|d| clip(&d, 500)), image_url, site }
}

fn clip(s: &str, n: usize) -> String {
    let s = s.split_whitespace().collect::<Vec<_>>().join(" ");
    if s.chars().count() <= n { s } else { s.chars().take(n - 1).collect::<String>() + "…" }
}

/// Every `<meta>` tag's (property-or-name, content) pair.
fn meta_tags(html: &str) -> Vec<(String, String)> {
    let lower = html.to_ascii_lowercase();
    let mut out = Vec::new();
    let mut from = 0;
    while let Some(i) = lower[from..].find("<meta") {
        let start = from + i;
        let end = lower[start..].find('>').map(|e| start + e).unwrap_or(lower.len());
        let tag = &html[start..end];
        let attrs = attributes(tag);
        let key = attrs.iter().find(|(k, _)| k == "property" || k == "name").map(|(_, v)| v.clone());
        let content = attrs.iter().find(|(k, _)| k == "content").map(|(_, v)| decode(v));
        if let (Some(k), Some(c)) = (key, content) {
            out.push((k, c.trim().to_string()));
        }
        from = end.max(start + 5);
    }
    out
}

/// `name="value"` / `name='value'` / `name=value` pairs of one tag (keys lowercased).
fn attributes(tag: &str) -> Vec<(String, String)> {
    let chars: Vec<char> = tag.chars().collect();
    let mut out = Vec::new();
    let mut i = 0;
    // skip "<meta"
    while i < chars.len() && !chars[i].is_whitespace() {
        i += 1;
    }
    while i < chars.len() {
        while i < chars.len() && (chars[i].is_whitespace() || chars[i] == '/') {
            i += 1;
        }
        let ks = i;
        while i < chars.len() && chars[i] != '=' && !chars[i].is_whitespace() && chars[i] != '/' {
            i += 1;
        }
        let key: String = chars[ks..i].iter().collect::<String>().to_ascii_lowercase();
        if key.is_empty() {
            i += 1;
            continue;
        }
        if i < chars.len() && chars[i] == '=' {
            i += 1;
            let value: String = if i < chars.len() && (chars[i] == '"' || chars[i] == '\'') {
                let q = chars[i];
                i += 1;
                let vs = i;
                while i < chars.len() && chars[i] != q {
                    i += 1;
                }
                let v = chars[vs..i].iter().collect();
                i += 1;
                v
            } else {
                let vs = i;
                while i < chars.len() && !chars[i].is_whitespace() {
                    i += 1;
                }
                chars[vs..i].iter().collect()
            };
            out.push((key, value));
        } else {
            out.push((key, String::new()));
        }
    }
    out
}

fn title_tag(html: &str) -> Option<String> {
    let lower = html.to_ascii_lowercase();
    let start = lower.find("<title")?;
    let open_end = start + lower[start..].find('>')? + 1;
    let close = open_end + lower[open_end..].find("</title>")?;
    Some(decode(html[open_end..close].trim())).filter(|t| !t.is_empty())
}

/// The few HTML entities that show up in titles.
fn decode(s: &str) -> String {
    let mut out = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&mdash;", "—").replace("&ndash;", "–");
    out = out.replace("&amp;", "&");
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_open_graph_first() {
        let html = r#"<html><head><title>Fallback</title>
            <meta property="og:title" content="Roses &amp; pruning">
            <meta name="description" content='Plain description'>
            <META PROPERTY="og:description" CONTENT="When to cut back">
            <meta property="og:image" content="/img/rose.jpg" />
            <meta property="og:site_name" content="Garden Weekly"></head>"#;
        let b = parse("https://example.com/roses", "https://www.example.com/roses", html);
        assert_eq!(b.title.as_deref(), Some("Roses & pruning"));
        assert_eq!(b.description.as_deref(), Some("When to cut back"));
        assert_eq!(b.image_url.as_deref(), Some("https://www.example.com/img/rose.jpg"));
        assert_eq!(b.site.as_deref(), Some("Garden Weekly"));
        assert_eq!(b.url, "https://example.com/roses");
    }

    #[test]
    fn falls_back_to_title_and_host() {
        let b = parse("https://www.example.org/a", "https://www.example.org/a", "<head><title>\n  A  page\n</title><meta name=description content=short></head>");
        assert_eq!(b.title.as_deref(), Some("A page"));
        assert_eq!(b.description.as_deref(), Some("short"));
        assert_eq!(b.site.as_deref(), Some("example.org"));
        assert_eq!(b.image_url, None);
    }

    #[test]
    fn only_web_links_are_fetched() {
        assert!(check_url("https://example.com").is_ok());
        assert!(check_url("file:///etc/passwd").is_err());
        assert!(check_url("javascript:alert(1)").is_err());
    }
}
