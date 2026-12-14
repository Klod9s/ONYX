//! Streaming history-card summaries. Mirror SessionData.readQuickSummary,
//! including the legacy time column and the limit in Java UTF-16 code units.
use memchr::memchr3_iter;
use std::io::BufRead;

const MAX_CHARS: usize = 256 * 1024;
// One UTF-16 code unit needs at most three UTF-8 bytes. A supplementary
// character occupies two units. Check the exact length once the row is whole.
const MAX_BYTES: usize = 3 * MAX_CHARS;

fn append(buf: &mut Vec<u8>, bytes: &[u8]) -> Option<()> {
    if bytes.len() > MAX_BYTES - buf.len() {
        return None;
    }
    buf.try_reserve(bytes.len()).ok()?;
    buf.extend_from_slice(bytes);
    Some(())
}

/// Borrow ordinary records directly from the input buffer. Only split or
/// multiline records use scratch. A doubled quote toggles the state twice,
/// even when the pair straddles a buffer boundary.
pub(super) fn read(mut reader: impl BufRead) -> Option<[f64; 5]> {
    let mut summary = Summary::default();
    let mut scratch = Vec::new();
    let mut quoted = false;
    let mut skip_lf = false;
    loop {
        let bytes = reader.fill_buf().ok()?;
        if bytes.is_empty() {
            break;
        }
        let mut start = 0;
        for pos in memchr3_iter(b'"', b'\r', b'\n', bytes) {
            if bytes[pos] == b'"' {
                quoted = !quoted;
                continue;
            }
            if skip_lf && pos == start && bytes[pos] == b'\n' {
                skip_lf = false;
                start = pos + 1;
                continue;
            }
            skip_lf = bytes[pos] == b'\r';
            let part = &bytes[start..pos];
            if quoted {
                append(&mut scratch, part)?;
                append(&mut scratch, b"\n")?;
            } else if scratch.is_empty() {
                summary.consume(part)?;
            } else {
                append(&mut scratch, part)?;
                summary.consume(&scratch)?;
                scratch.clear();
            }
            start = pos + 1;
        }
        if start < bytes.len() {
            skip_lf = false;
            append(&mut scratch, &bytes[start..])?;
        }
        let consumed = bytes.len();
        reader.consume(consumed);
    }
    if quoted {
        return None;
    }
    if !scratch.is_empty() {
        summary.consume(&scratch)?;
    }
    summary.finish()
}

// We only need unescaped numeric values. Leave escaped quote pairs in the
// returned slice, since a field containing a literal quote isn't a number.
#[inline]
fn field<'a>(remaining: &mut &'a str) -> Option<&'a str> {
    let text = *remaining;
    let Some(content) = text.strip_prefix('"') else {
        // Short numeric fields dominate. Let Java interpret nonstandard quoting.
        for (i, &byte) in text.as_bytes().iter().enumerate() {
            match byte {
                b',' => {
                    *remaining = &text[i + 1..];
                    return Some(&text[..i]);
                }
                b'"' => return None,
                _ => {}
            }
        }
        *remaining = "";
        return Some(text);
    };
    let mut offset = 0;
    loop {
        let end = offset + content[offset..].find('"')?;
        let rest = &content[end + 1..];
        if rest.starts_with('"') {
            offset = end + 2;
            continue;
        }
        *remaining = if rest.is_empty() {
            ""
        } else {
            rest.strip_prefix(',')?
        };
        return Some(&content[..end]);
    }
}

fn trim(text: &str) -> &str {
    text.trim_matches(|c| c <= ' ')
}

fn number(text: &str) -> Option<f64> {
    let text = trim(text);
    match text.parse::<f64>() {
        Ok(n) if n.is_finite() => Some(n),
        // Double.parseDouble also accepts hex floats and type suffixes.
        // Defer these rare forms to Java rather than silently losing values.
        Err(_) if text.ends_with(['f', 'F', 'd', 'D']) || text.contains(['x', 'X']) => None,
        _ => Some(-1.0),
    }
}

fn seconds(text: &str, fallback: f64) -> Option<f64> {
    let mut total = 0.0;
    for (n, part) in text.split(':').enumerate() {
        let value = number(part)?;
        if n >= 3 || value < 0.0 {
            return Some(fallback);
        }
        total = total * 60.0 + value;
    }
    Some(if total.is_finite() { total } else { fallback })
}

#[derive(Default)]
enum Section {
    #[default]
    Metadata,
    Header,
    Readings,
}

#[derive(Default)]
struct Summary {
    section: Section,
    offset: usize,
    rows: u64,
    last: f64,
    fps_count: u64,
    fps_sum: f64,
    first_battery: Option<f64>,
    last_battery: Option<f64>,
}

impl Summary {
    fn consume(&mut self, bytes: &[u8]) -> Option<()> {
        if bytes.len() > MAX_BYTES {
            return None;
        }
        let mut line = std::str::from_utf8(bytes).ok()?;
        if bytes.len() > MAX_CHARS && line.encode_utf16().count() > MAX_CHARS {
            return None;
        }
        match self.section {
            Section::Metadata => {
                if line == "PERFORMANCE READINGS" {
                    self.section = Section::Header;
                }
                return Some(());
            }
            Section::Header => {
                field(&mut line)?;
                self.offset =
                    usize::from(trim(field(&mut line)?).eq_ignore_ascii_case("Time (ms)"));
                self.section = Section::Readings;
                return Some(());
            }
            Section::Readings => {}
        }
        if line.is_empty() {
            return Some(());
        }
        let mut cols = [""; 8];
        for (index, col) in cols.iter_mut().enumerate() {
            // A trailing comma still introduces one final empty field.
            let before = line;
            *col = field(&mut line)?;
            if index < 7 && line.is_empty() && !before.ends_with(',') {
                return Some(());
            }
        }
        let ms = if self.offset == 1 {
            number(cols[1])?
        } else {
            -1.0
        };
        self.last = if ms >= 0.0 {
            ms / 1000.0
        } else {
            seconds(cols[0], if self.rows == 0 { 0.0 } else { self.last + 1.0 })?
        };
        self.rows += 1;
        let fps = number(cols[2 + self.offset])?;
        if fps > 0.0 {
            self.fps_sum += fps;
            self.fps_count += 1;
        }
        let battery = number(cols[6 + self.offset])?;
        if battery >= 0.0 {
            self.first_battery.get_or_insert(battery);
            self.last_battery = Some(battery);
        }
        Some(())
    }

    fn finish(self) -> Option<[f64; 5]> {
        if self.rows == 0 {
            return None;
        }
        Some([
            self.rows as f64,
            self.last,
            if self.fps_count > 0 {
                self.fps_sum / self.fps_count as f64
            } else {
                -1.0
            },
            self.first_battery.unwrap_or(-1.0),
            self.last_battery.unwrap_or(-1.0),
        ])
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufReader, Cursor};

    const HEADER: &str =
        "PERFORMANCE READINGS\nTime,Time (ms),App,FPS,Current,Voltage,Power,Battery,Temperature\n";
    const ROW: &str = "00:01,1250,game,60,-100,4,-.4,90,35\n";

    #[test]
    fn every_chunk_boundary_including_utf8_crlf_and_escaped_quotes() {
        let csv = format!(
            "Summary\r\n\"first\r\nPERFORMANCE READINGS\r\nlast\"\r\n{HEADER}\
            00:01,1250,\"🚀, 漢字 \"\"one\"\"\r\ntwo\",60,-100,4,-.4,90,35,1,2,3,4,5,6,7,8\r\n\
            00:02,2500,game,120,0,4,0,89,35\r\n00:03,3750,game,,0,4,0,,35"
        );
        for n in 1..=csv.len() {
            let reader = BufReader::with_capacity(n, Cursor::new(csv.as_bytes()));
            assert_eq!(read(reader), Some([3., 3.75, 90., 90., 89.]), "chunk {n}");
        }
    }

    #[test]
    fn legacy_timestamps_short_rows_and_empty_last_field() {
        let csv = "PERFORMANCE READINGS\rTime,App,FPS,Current,Voltage,Power,Battery,Temperature\r\
            0.5,x,60,-1,4,0,0,\rtoo,short,999,0,0,0,55\r\
            01:02:03.5,\"two\nlines\",0,0,0,0,10,35\r\
            00:-1,a,120,0,0,0,20,35";
        assert_eq!(read(csv.as_bytes()), Some([3., 3724.5, 90., 0., 20.]));
    }

    #[test]
    fn file_size_is_independent_of_record_size() {
        let csv = format!("{HEADER}{}", ROW.repeat(50000));
        let reader = BufReader::with_capacity(65536, Cursor::new(csv.as_bytes()));
        assert_eq!(read(reader), Some([50000., 1.25, 60., 90., 90.]));
    }

    #[test]
    fn exact_java_limit_includes_non_ascii_and_normalized_newlines() {
        for ch in ["a", "界", "🦀"] {
            let n = MAX_CHARS - 4; // two quotes, a letter, and a normalized line break
            let field = ch.repeat(n / ch.encode_utf16().count());
            let csv = format!("\"{field}\r\nx\"\r\n{HEADER}{ROW}");
            let scan = |s: &str| read(BufReader::with_capacity(8191, Cursor::new(s.as_bytes())));
            assert_eq!(scan(&csv), Some([1., 1.25, 60., 90., 90.]));
            assert_eq!(scan(&csv.replacen('x', "xy", 1)), None);
        }
    }

    #[test]
    fn corrupt_or_oversized_tail_never_returns_partial_summary() {
        for tail in [
            "x".repeat(MAX_CHARS + 1),
            format!("\"{}\n{}\"", "a".repeat(140000), "b".repeat(140000)),
            "\"unclosed\n".to_string(),
        ] {
            let csv = format!("{HEADER}{ROW}{tail}");
            assert_eq!(read(BufReader::with_capacity(4096, csv.as_bytes())), None);
        }
        assert_eq!(read(HEADER.as_bytes()), None);
        assert_eq!(read(&b"\xff\x80"[..]), None);
    }

    #[test]
    fn uncommon_numbers_and_nonstandard_quotes_defer_to_java() {
        for row in [
            "00:02,2000,game,0x1.ep5,0,4,0,90",
            "00:02,2000,game,60,0,4,0,90d",
            "00:02,2000,some\"name,here\",60,0,4,0,90",
        ] {
            let csv = format!("{HEADER}{ROW}{row}");
            assert_eq!(read(csv.as_bytes()), None);
        }
        let csv = format!("{HEADER}00:01,1.25e3,game,6E1,0,4,0, 90 ");
        assert_eq!(read(csv.as_bytes()), Some([1., 1.25, 60., 90., 90.]));
    }

    #[test]
    fn missing_ms_uses_legacy_column_and_sparse_battery_is_kept() {
        let csv = format!("{HEADER}00:01,NaN,game,0,0,0,0,\n00:02.25,,game,90.5,0,0,0,91");
        assert_eq!(read(csv.as_bytes()), Some([2., 2.25, 90.5, 91., 91.]));
    }
}
