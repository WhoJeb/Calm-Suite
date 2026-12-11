//! Fractional position keys (spec §3): how siblings stay in order without renumbering.
//!
//! Blocks under one parent, placements under one page, properties, views and
//! favourites are ordered by a short string per row: "a0", "a1", "a0V" … To put
//! a row between two others we make a NEW key that sorts between theirs, and
//! only that one row changes. That matters for sync: moving a block is one small
//! change to one row, so two devices reordering different things never touch
//! the same rows.
//!
//! This is a straight port of `generateKeyBetween` from the npm package
//! `fractional-indexing` 4.0.0, the same algorithm the server (Python), the
//! editor (TypeScript) and Android (Kotlin) use. The shared vectors in
//! `Calm Notes/shared/test-vectors/positions.json` pin it down (see the tests).
//!
//! How a key is built: an *integer part* then an optional *fraction*.
//! - The first character says how long the integer part is: "a" = 2 characters
//!   ("a0".."az"), "b" = 3, … and "Z" = 2 going downwards ("Zz" is just below
//!   "a0"), "Y" = 3 …
//! - The fraction is extra base-62 digits used to squeeze between neighbouring
//!   integers ("a0" < "a0V" < "a1"). It never ends in "0".
//!
//! Keys compare by code point, which is what Rust's `str` comparison does:
//! "Z" < "a", "9" < "A". Ties sort by row id.

use crate::error::{AppError, AppResult};

const DIGITS: &str = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
const ZERO: char = '0';

fn bad(msg: impl Into<String>) -> AppError {
    AppError::Invalid(msg.into())
}

fn digit_index(c: char) -> AppResult<usize> {
    DIGITS.find(c).ok_or_else(|| bad(format!("invalid character in position key: {c}")))
}

fn digit(i: usize) -> char {
    DIGITS.as_bytes()[i] as char
}

fn smallest_integer() -> String {
    format!("A{}", "0".repeat(26))
}

/// A fraction strictly between fractions `a` and `b` (`None` = no upper bound).
/// `a` may be "" (meaning 0). Neither ends in "0".
fn midpoint(a: &str, b: Option<&str>) -> AppResult<String> {
    if let Some(b) = b {
        if a >= b {
            return Err(bad(format!("{a} >= {b}")));
        }
    }
    if a.ends_with(ZERO) || b.is_some_and(|b| b.ends_with(ZERO)) {
        return Err(bad("trailing zero"));
    }
    let ac: Vec<char> = a.chars().collect();
    if let Some(b) = b {
        if !b.is_empty() {
            // Skip the digits both share; the answer keeps that common prefix.
            let bc: Vec<char> = b.chars().collect();
            let mut n = 0;
            while ac.get(n).copied().unwrap_or(ZERO) == bc[n] {
                n += 1;
            }
            if n > 0 {
                let rest_a: String = ac.iter().skip(n).collect();
                let rest_b: String = bc[n..].iter().collect();
                let prefix: String = bc[..n].iter().collect();
                return Ok(prefix + &midpoint(&rest_a, Some(&rest_b))?);
            }
        }
    }
    let digit_a = match ac.first() {
        Some(c) => digit_index(*c)?,
        None => 0,
    };
    let digit_b = match b {
        Some(b) if !b.is_empty() => digit_index(b.chars().next().unwrap())?,
        // An empty upper bound can't happen for a valid key; treat like "none".
        _ => DIGITS.len(),
    };
    if digit_b - digit_a > 1 {
        // Room for a digit strictly between: take the middle one (halves round up, as JS Math.round).
        return Ok(digit((digit_a + digit_b).div_ceil(2)).to_string());
    }
    // Consecutive digits: keep a's digit and look for room after it.
    if let Some(b) = b {
        if b.chars().count() > 1 {
            return Ok(b.chars().next().unwrap().to_string());
        }
    }
    let rest_a: String = ac.iter().skip(1).collect();
    Ok(format!("{}{}", digit(digit_a), midpoint(&rest_a, None)?))
}

fn integer_length(head: char) -> AppResult<usize> {
    match head {
        'a'..='z' => Ok(head as usize - 'a' as usize + 2),
        'A'..='Z' => Ok('Z' as usize - head as usize + 2),
        _ => Err(bad(format!("invalid position key head: {head}"))),
    }
}

fn integer_part(key: &str) -> AppResult<&str> {
    let head = key.chars().next().ok_or_else(|| bad("empty position key"))?;
    let len = integer_length(head)?;
    if len > key.len() {
        return Err(bad(format!("invalid position key: {key}")));
    }
    Ok(&key[..len])
}

/// Errors unless `key` is a well-formed position key.
pub fn validate(key: &str) -> AppResult<()> {
    if key.is_empty() {
        return Err(bad("a position must be a non-empty string"));
    }
    if key.chars().any(|c| !DIGITS.contains(c)) {
        return Err(bad(format!("invalid character in position key: {key}")));
    }
    if key == smallest_integer() {
        return Err(bad(format!("invalid position key: {key}")));
    }
    let int = integer_part(key)?;
    if key[int.len()..].ends_with(ZERO) {
        return Err(bad(format!("invalid position key: {key}")));
    }
    Ok(())
}

fn increment_integer(x: &str) -> AppResult<Option<String>> {
    let head = x.chars().next().unwrap();
    let mut digs: Vec<char> = x.chars().skip(1).collect();
    let mut carry = true;
    let mut i = digs.len();
    while carry && i > 0 {
        i -= 1;
        let d = digit_index(digs[i])? + 1;
        if d == DIGITS.len() {
            digs[i] = ZERO;
        } else {
            digs[i] = digit(d);
            carry = false;
        }
    }
    if !carry {
        return Ok(Some(format!("{head}{}", digs.iter().collect::<String>())));
    }
    // Every digit rolled over: the next head letter (a longer or shorter integer).
    if head == 'Z' {
        return Ok(Some("a0".into()));
    }
    if head == 'z' {
        return Ok(None);
    }
    let h = (head as u8 + 1) as char;
    if h > 'a' {
        digs.push(ZERO);
    } else {
        digs.pop();
    }
    Ok(Some(format!("{h}{}", digs.iter().collect::<String>())))
}

fn decrement_integer(x: &str) -> AppResult<Option<String>> {
    let head = x.chars().next().unwrap();
    let mut digs: Vec<char> = x.chars().skip(1).collect();
    let mut borrow = true;
    let mut i = digs.len();
    while borrow && i > 0 {
        i -= 1;
        let d = digit_index(digs[i])?;
        if d == 0 {
            digs[i] = digit(DIGITS.len() - 1);
        } else {
            digs[i] = digit(d - 1);
            borrow = false;
        }
    }
    if !borrow {
        return Ok(Some(format!("{head}{}", digs.iter().collect::<String>())));
    }
    if head == 'a' {
        return Ok(Some("Zz".into()));
    }
    if head == 'A' {
        return Ok(None);
    }
    let h = (head as u8 - 1) as char;
    if h < 'Z' {
        digs.push('z');
    } else {
        digs.pop();
    }
    Ok(Some(format!("{h}{}", digs.iter().collect::<String>())))
}

/// A new key after `a` and before `b` (`None` = no neighbour on that side).
/// As in fractional-indexing 4.x, `a > b` swaps them; equal keys are an error.
pub fn key_between(a: Option<&str>, b: Option<&str>) -> AppResult<String> {
    if let Some(a) = a {
        validate(a)?;
    }
    if let Some(b) = b {
        validate(b)?;
    }
    let (a, b) = match (a, b) {
        (Some(x), Some(y)) if x == y => return Err(bad(format!("{x} == {y}: no key fits between equal keys"))),
        (Some(x), Some(y)) if x > y => (Some(y), Some(x)),
        other => other,
    };
    match (a, b) {
        (None, None) => Ok("a0".into()),
        (None, Some(b)) => {
            let ib = integer_part(b)?;
            let fb = &b[ib.len()..];
            if ib == smallest_integer() {
                return Ok(format!("{ib}{}", midpoint("", Some(fb))?));
            }
            if ib < b {
                return Ok(ib.to_string());
            }
            decrement_integer(ib)?.ok_or_else(|| bad("cannot decrement any more"))
        }
        (Some(a), None) => {
            let ia = integer_part(a)?;
            let fa = &a[ia.len()..];
            match increment_integer(ia)? {
                Some(i) => Ok(i),
                None => Ok(format!("{ia}{}", midpoint(fa, None)?)),
            }
        }
        (Some(a), Some(b)) => {
            let ia = integer_part(a)?;
            let fa = &a[ia.len()..];
            let ib = integer_part(b)?;
            let fb = &b[ib.len()..];
            if ia == ib {
                return Ok(format!("{ia}{}", midpoint(fa, Some(fb))?));
            }
            let i = increment_integer(ia)?.ok_or_else(|| bad("cannot increment any more"))?;
            if i.as_str() < b {
                return Ok(i);
            }
            Ok(format!("{ia}{}", midpoint(fa, None)?))
        }
    }
}

/// A key after every key in `existing` (for "append at the end").
pub fn after_all<'a>(existing: impl IntoIterator<Item = &'a str>) -> AppResult<String> {
    let last = existing.into_iter().max();
    key_between(last, None)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    fn vectors() -> Value {
        let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../shared/test-vectors/positions.json");
        serde_json::from_str(&std::fs::read_to_string(path).expect("positions.json")).unwrap()
    }

    #[test]
    fn shared_between_vectors() {
        let v = vectors();
        for case in v["between"].as_array().unwrap() {
            let a = case["a"].as_str();
            let b = case["b"].as_str();
            let got = key_between(a, b);
            if case["error"].as_bool().unwrap_or(false) {
                assert!(got.is_err(), "{}: expected an error, got {got:?}", case["name"]);
            } else {
                assert_eq!(got.unwrap(), case["expected"].as_str().unwrap(), "{}", case["name"]);
            }
        }
    }

    #[test]
    fn shared_chain_vectors() {
        let v = vectors();
        for case in v["chains"].as_array().unwrap() {
            let start_a = case["start_a"].as_str().map(str::to_string);
            let start_b = case["start_b"].as_str().map(str::to_string);
            let (mut a, mut b) = (start_a.clone(), start_b.clone());
            let mut got = Vec::new();
            for _ in case["expected"].as_array().unwrap() {
                let k = key_between(a.as_deref(), b.as_deref()).unwrap();
                match case["move"].as_str().unwrap() {
                    "append" => a = Some(k.clone()),
                    "prepend" => b = Some(k.clone()),
                    "insert_after_a" => b = Some(k.clone()),
                    "insert_before_b" => a = Some(k.clone()),
                    m => panic!("unknown move {m}"),
                }
                got.push(Value::String(k));
            }
            assert_eq!(Value::Array(got), case["expected"], "{}", case["name"]);
        }
    }

    #[test]
    fn shared_sort_vectors() {
        let v = vectors();
        for case in v["sort"].as_array().unwrap() {
            let mut items: Vec<(String, String)> = case["items"]
                .as_array()
                .unwrap()
                .iter()
                .map(|i| (i["position"].as_str().unwrap().to_string(), i["id"].as_str().unwrap().to_string()))
                .collect();
            items.sort();
            let ids: Vec<Value> = items.into_iter().map(|(_, id)| Value::String(id)).collect();
            assert_eq!(Value::Array(ids), case["expected"], "{}", case["name"]);
        }
    }

    #[test]
    fn after_all_appends() {
        assert_eq!(after_all([]).unwrap(), "a0");
        assert_eq!(after_all(["a0", "a3", "a1"]).unwrap(), "a4");
    }
}
