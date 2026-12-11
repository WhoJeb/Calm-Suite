//! A small, careful iCalendar (RFC 5545) reader: unfolds lines, splits each
//! content line into name, parameters and value, and builds the
//! BEGIN/END component tree. It knows nothing about calendars; `import`
//! gives the properties meaning. Pure.

/// One content line, e.g. `DTSTART;TZID=Europe/London:20270104T090000`.
#[derive(Debug, Clone, PartialEq)]
pub struct Prop {
    /// Upper-cased name.
    pub name: String,
    /// (upper-cased name, value without quotes).
    pub params: Vec<(String, String)>,
    /// Raw value (still escaped for TEXT values; see [`unescape`]).
    pub value: String,
    /// The unfolded line as it was in the file (for "Imported details").
    pub raw: String,
}

impl Prop {
    pub fn param(&self, name: &str) -> Option<&str> {
        self.params.iter().find(|(k, _)| k == name).map(|(_, v)| v.as_str())
    }
    /// The value as text (escapes removed).
    pub fn text(&self) -> String {
        unescape(&self.value)
    }
}

/// A component such as VCALENDAR, VEVENT, VALARM, VTIMEZONE.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Component {
    pub name: String,
    pub props: Vec<Prop>,
    pub children: Vec<Component>,
}

impl Component {
    pub fn prop(&self, name: &str) -> Option<&Prop> {
        self.props.iter().find(|p| p.name == name)
    }
    pub fn all<'a>(&'a self, name: &'a str) -> impl Iterator<Item = &'a Prop> + 'a {
        self.props.iter().filter(move |p| p.name == name)
    }
    pub fn children_named<'a>(&'a self, name: &'a str) -> impl Iterator<Item = &'a Component> + 'a {
        self.children.iter().filter(move |c| c.name == name)
    }
}

#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum ParseError {
    #[error("this is not an iCalendar file (no BEGIN:VCALENDAR)")]
    NotICalendar,
    #[error("line {0}: END:{1} does not match BEGIN:{2}")]
    Mismatched(usize, String, String),
}

/// Join folded lines (a line starting with a space or tab continues the
/// previous one). Accepts CRLF and bare LF. Returns (line number, line).
pub fn unfold(text: &str) -> Vec<(usize, String)> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let mut out: Vec<(usize, String)> = Vec::new();
    for (i, line) in text.split('\n').enumerate() {
        let line = line.strip_suffix('\r').unwrap_or(line);
        if let Some(rest) = line.strip_prefix([' ', '\t']) {
            if let Some(last) = out.last_mut() {
                last.1.push_str(rest);
                continue;
            }
        }
        if !line.trim().is_empty() {
            out.push((i + 1, line.to_string()));
        }
    }
    out
}

/// Split one unfolded line. Parameter values may be quoted (and then contain
/// `:` `;` `,`). Returns None for a line without a `:`.
pub fn parse_line(line: &str) -> Option<Prop> {
    let mut params = Vec::new();
    let (mut idx, mut sep) = line.char_indices().find(|(_, c)| *c == ';' || *c == ':')?;
    let name = &line[..idx];
    // Parameters
    while sep == ';' {
        let rest = &line[idx + 1..];
        let eq = rest.find('=')?;
        let pname = rest[..eq].trim().to_ascii_uppercase();
        let mut j = idx + 1 + eq + 1;
        let mut value = String::new();
        let mut in_quotes = false;
        loop {
            if j >= line.len() {
                return None;
            }
            let c = line[j..].chars().next()?;
            if c == '"' {
                in_quotes = !in_quotes;
            } else if !in_quotes && (c == ';' || c == ':') {
                break;
            } else {
                value.push(c);
            }
            j += c.len_utf8();
        }
        params.push((pname, value));
        idx = j;
        sep = line[j..].chars().next()?;
    }
    Some(Prop { name: name.trim().to_ascii_uppercase(), params, value: line[idx + 1..].to_string(), raw: line.to_string() })
}

/// Parse a whole file into its VCALENDAR components.
pub fn parse(text: &str) -> Result<Vec<Component>, ParseError> {
    let mut stack: Vec<Component> = Vec::new();
    let mut calendars = Vec::new();
    for (n, line) in unfold(text) {
        let Some(p) = parse_line(&line) else { continue };
        match p.name.as_str() {
            "BEGIN" => stack.push(Component { name: p.value.trim().to_ascii_uppercase(), ..Default::default() }),
            "END" => {
                let name = p.value.trim().to_ascii_uppercase();
                let Some(c) = stack.pop() else { continue };
                if c.name != name {
                    return Err(ParseError::Mismatched(n, name, c.name));
                }
                match stack.last_mut() {
                    Some(parent) => parent.children.push(c),
                    None if c.name == "VCALENDAR" => calendars.push(c),
                    None => {}
                }
            }
            _ => {
                if let Some(c) = stack.last_mut() {
                    c.props.push(p);
                }
            }
        }
    }
    // Tolerate a missing final END:VCALENDAR.
    while let Some(c) = stack.pop() {
        match stack.last_mut() {
            Some(parent) => parent.children.push(c),
            None if c.name == "VCALENDAR" => calendars.push(c),
            None => {}
        }
    }
    if calendars.is_empty() {
        return Err(ParseError::NotICalendar);
    }
    Ok(calendars)
}

/// TEXT value escapes: `\n` `\N` → newline, `\,` `\;` `\\` → the character.
pub fn unescape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut it = s.chars();
    while let Some(c) = it.next() {
        if c == '\\' {
            match it.next() {
                Some('n' | 'N') => out.push('\n'),
                Some(other) => out.push(other),
                None => out.push('\\'),
            }
        } else {
            out.push(c);
        }
    }
    out
}

/// Split a TEXT list value (e.g. CATEGORIES) on unescaped commas, unescaping each part.
pub fn split_text_list(s: &str) -> Vec<String> {
    let mut parts = Vec::new();
    let mut cur = String::new();
    let mut escaped = false;
    for c in s.chars() {
        if escaped {
            cur.push('\\');
            cur.push(c);
            escaped = false;
        } else if c == '\\' {
            escaped = true;
        } else if c == ',' {
            parts.push(unescape(&cur));
            cur.clear();
        } else {
            cur.push(c);
        }
    }
    parts.push(unescape(&cur));
    parts.into_iter().map(|p| p.trim().to_string()).filter(|p| !p.is_empty()).collect()
}

/// Escape a TEXT value for writing.
pub fn escape(s: &str) -> String {
    s.replace('\\', "\\\\").replace(';', "\\;").replace(',', "\\,").replace("\r\n", "\\n").replace('\n', "\\n")
}

/// Fold a content line to at most 75 octets per line, never splitting a
/// UTF-8 character, joined with CRLF + space.
pub fn fold(line: &str) -> String {
    let mut out = String::new();
    let mut count = 0;
    for c in line.chars() {
        let n = c.len_utf8();
        if count + n > 75 {
            out.push_str("\r\n ");
            count = 1;
        }
        out.push(c);
        count += n;
    }
    out
}

/// A DURATION value (`-P1DT2H`, `PT15M`, `P2W`) in seconds.
pub fn parse_duration(s: &str) -> Option<i64> {
    let s = s.trim();
    let (sign, rest) = match s.as_bytes().first()? {
        b'-' => (-1, &s[1..]),
        b'+' => (1, &s[1..]),
        _ => (1, s),
    };
    let rest = rest.strip_prefix('P')?;
    let mut total = 0i64;
    let mut num = String::new();
    let mut in_time = false;
    let mut any = false;
    for c in rest.chars() {
        match c {
            'T' => in_time = true,
            '0'..='9' => num.push(c),
            'W' | 'D' | 'H' | 'M' | 'S' => {
                let n: i64 = num.parse().ok()?;
                num.clear();
                any = true;
                total += n * match (c, in_time) {
                    ('W', false) => 7 * 86400,
                    ('D', false) => 86400,
                    ('H', true) => 3600,
                    ('M', true) => 60,
                    ('S', true) => 1,
                    _ => return None,
                };
            }
            _ => return None,
        }
    }
    (any && num.is_empty()).then_some(sign * total)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unfolds_and_splits_quoted_params() {
        let text = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:Long\r\n  title\r\nATTENDEE;CN=\"Doe, Jane: PhD\";ROLE=REQ-PARTICIPANT:mailto:jane@example.com\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";
        let cals = parse(text).unwrap();
        let ev = &cals[0].children[0];
        assert_eq!(ev.prop("SUMMARY").unwrap().value, "Long title");
        let a = ev.prop("ATTENDEE").unwrap();
        assert_eq!(a.param("CN"), Some("Doe, Jane: PhD"));
        assert_eq!(a.param("ROLE"), Some("REQ-PARTICIPANT"));
        assert_eq!(a.value, "mailto:jane@example.com");
    }

    #[test]
    fn text_escapes_and_lists() {
        assert_eq!(unescape(r"a\, b\; c\\d\nnext"), "a, b; c\\d\nnext");
        assert_eq!(split_text_list(r"Work,Family\, friends, "), vec!["Work", "Family, friends"]);
        assert_eq!(unescape(&escape("x, y; z\\ \n w")), "x, y; z\\ \n w");
    }

    #[test]
    fn durations() {
        assert_eq!(parse_duration("-PT15M"), Some(-900));
        assert_eq!(parse_duration("-P1DT2H"), Some(-93600));
        assert_eq!(parse_duration("P2W"), Some(1209600));
        assert_eq!(parse_duration("PT0S"), Some(0));
        assert_eq!(parse_duration("P1H"), None);
        assert_eq!(parse_duration("nonsense"), None);
    }

    #[test]
    fn folds_at_75_octets_without_splitting_characters() {
        let line = format!("DESCRIPTION:{}", "é".repeat(60));
        let folded = fold(&line);
        for l in folded.split("\r\n") {
            assert!(l.len() <= 75, "{} octets", l.len());
        }
        assert_eq!(unfold(&folded)[0].1, line);
    }

    #[test]
    fn rejects_non_icalendar() {
        assert_eq!(parse("hello"), Err(ParseError::NotICalendar));
    }
}
