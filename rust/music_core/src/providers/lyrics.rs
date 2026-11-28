use async_trait::async_trait;
use once_cell::sync::Lazy;
use quick_xml::events::Event;
use quick_xml::Reader;
use regex::Regex;
use reqwest::Client;
use serde::Deserialize;

use crate::models::{LyricLine, LyricWord, MusicError, SyncedLyrics, Track};

static LINE_TS_RE: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"^\[(\d{1,2}):(\d{2})\.(\d{2,3})\](.*)$").unwrap());
static VOCALIST_RE: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"^(v\d+|bg)\s*:\s*(.*)$").unwrap());
static WORD_TOKEN_RE: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"<(\d{1,2}):(\d{2})\.(\d{2,3})>([^<]*)").unwrap());

#[async_trait]
pub trait LyricsProvider: Send + Sync {
    async fn fetch_lyrics(&self, track: &Track) -> Result<SyncedLyrics, MusicError>;
}

pub struct CompositeLyricsProvider {
    client: Client,
}

#[derive(Deserialize)]
struct LrcLibResponse {
    #[serde(rename = "syncedLyrics")]
    synced_lyrics: Option<String>,
}

impl CompositeLyricsProvider {
    pub fn new(client: Client) -> Self {
        Self { client }
    }

    async fn fetch_youtube_srv3(&self, video_id: &str) -> Option<SyncedLyrics> {
        let url = format!("https://www.youtube.com/api/timedtext?v={video_id}&lang=en&fmt=srv3");
        let xml = self.client.get(&url).send().await.ok()?.text().await.ok()?;
        let lines = parse_srv3_xml(&xml).ok()?;
        if lines.is_empty() {
            return None;
        }
        let has_word_sync = lines.iter().any(|l| !l.words.is_empty());
        Some(SyncedLyrics {
            track_id: video_id.to_string(),
            source: "YouTube SRV3".into(),
            has_word_sync,
            lines,
        })
    }

    async fn fetch_lrclib(&self, track: &Track) -> Option<SyncedLyrics> {
        let resp = self
            .client
            .get("https://lrclib.net/api/get")
            .query(&[
                ("track_name", track.title.as_str()),
                ("artist_name", track.artist.as_str()),
            ])
            .send()
            .await
            .ok()?
            .json::<LrcLibResponse>()
            .await
            .ok()?;

        let raw = resp.synced_lyrics?;
        let lines = parse_enhanced_lrc(&raw);
        if lines.is_empty() {
            return None;
        }
        let has_word_sync = lines.iter().any(|l| !l.words.is_empty());
        Some(SyncedLyrics {
            track_id: track.id.clone(),
            source: "LRCLIB".into(),
            has_word_sync,
            lines,
        })
    }
}

#[async_trait]
impl LyricsProvider for CompositeLyricsProvider {
    async fn fetch_lyrics(&self, track: &Track) -> Result<SyncedLyrics, MusicError> {
        let (srv3, lrclib) = tokio::join!(self.fetch_youtube_srv3(&track.id), self.fetch_lrclib(track));

        match (srv3, lrclib) {
            (Some(s), _) if s.has_word_sync => Ok(s),
            (_, Some(l)) if l.has_word_sync => Ok(l),
            (_, Some(l)) => Ok(l),
            (Some(s), None) => Ok(s),
            (None, None) => Err(MusicError::Provider {
                msg: "No synced lyrics found".into(),
            }),
        }
    }
}

/// Parses standard LRC and Apple Music / SpotiFLAC Enhanced LRC:
/// `[00:05.34]v1: <00:05.348>I <00:05.660>know ... <00:07.310>death<00:07.707>`
/// Preserves exact vocalist roles (`v1`, `v2`, `bg`), intra-word syllables (`warm` + `er `),
/// and explicit trailing end timestamps so instrumental breaks animate accurately.
pub fn parse_enhanced_lrc(input: &str) -> Vec<LyricLine> {
    let mut lines: Vec<LyricLine> = Vec::new();

    for raw_line in input.lines() {
        let trimmed = raw_line.trim();
        let Some(caps) = LINE_TS_RE.captures(trimmed) else {
            continue;
        };
        let mut line_start_ms = parse_ts_ms(&caps[1], &caps[2], &caps[3]);
        let mut body = caps[4].trim();

        // Detect optional background vocal wrapper `[bg:...]` or `v1:` / `v2:` / `bg:` prefix
        let mut vocalist = "v1".to_string();
        if body.starts_with("[bg:") && body.ends_with(']') {
            vocalist = "bg".to_string();
            body = &body[4..body.len() - 1].trim();
        } else if let Some(vcaps) = VOCALIST_RE.captures(body) {
            vocalist = vcaps[1].to_ascii_lowercase();
            body = vcaps.get(2).map(|m| m.as_str()).unwrap_or("").trim();
        }

        let mut words: Vec<LyricWord> = Vec::new();
        let mut explicit_end_ms: Option<u64> = None;

        for wcap in WORD_TOKEN_RE.captures_iter(body) {
            let ts = parse_ts_ms(&wcap[1], &wcap[2], &wcap[3]);
            let text = wcap.get(4).map(|m| m.as_str()).unwrap_or("");
            if text.is_empty() {
                // Closing end timestamp (e.g., `death<00:07.707>`)
                explicit_end_ms = Some(ts);
            } else {
                words.push(LyricWord {
                    text: text.to_string(),
                    start_ms: ts,
                    end_ms: ts + 350,
                });
            }
        }

        if let Some(first) = words.first() {
            line_start_ms = first.start_ms;
        }

        for i in 0..words.len().saturating_sub(1) {
            words[i].end_ms = words[i + 1].start_ms;
        }

        let line_end_ms = if let Some(end_ts) = explicit_end_ms {
            if let Some(last) = words.last_mut() {
                last.end_ms = end_ts.max(last.start_ms + 50);
            }
            end_ts
        } else {
            words.last().map(|w| w.end_ms).unwrap_or(line_start_ms + 3000)
        };

        let clean_text = if words.is_empty() {
            body.to_string()
        } else {
            words.iter().map(|w| w.text.as_str()).collect::<String>().trim().to_string()
        };

        if !clean_text.is_empty() {
            lines.push(LyricLine {
                start_ms: line_start_ms,
                end_ms: line_end_ms,
                text: clean_text,
                vocalist,
                words,
            });
        }
    }

    // Only backfill end_ms for lines that lacked an explicit closing timestamp
    for i in 0..lines.len().saturating_sub(1) {
        let next_start = lines[i + 1].start_ms;
        if lines[i].words.is_empty() || lines[i].end_ms <= lines[i].start_ms {
            lines[i].end_ms = next_start;
            if let Some(last_word) = lines[i].words.last_mut() {
                last_word.end_ms = next_start;
            }
        }
    }
    lines
}

/// Parses YouTube SRV3 timed-text XML (`<p t="12000" d="3400"><s t="0">Word </s><s t="420">two</s></p>`)
pub fn parse_srv3_xml(xml: &str) -> Result<Vec<LyricLine>, MusicError> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut lines = Vec::new();

    let mut cur_line_start: u64 = 0;
    let mut cur_line_dur: u64 = 0;
    let mut cur_words: Vec<LyricWord> = Vec::new();
    let mut cur_word_offset: u64 = 0;
    let mut in_p = false;
    let mut in_s = false;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(ref e)) => match e.name().as_ref() {
                b"p" => {
                    in_p = true;
                    cur_words.clear();
                    cur_line_start = attr_u64(e, b"t").unwrap_or(0);
                    cur_line_dur = attr_u64(e, b"d").unwrap_or(3000);
                }
                b"s" if in_p => {
                    in_s = true;
                    cur_word_offset = attr_u64(e, b"t").unwrap_or(0);
                }
                _ => {}
            },
            Ok(Event::Text(e)) => {
                let txt = e.unescape().unwrap_or_default().to_string();
                if in_s && !txt.is_empty() {
                    let abs_start = cur_line_start + cur_word_offset;
                    cur_words.push(LyricWord {
                        text: txt,
                        start_ms: abs_start,
                        end_ms: cur_line_start + cur_line_dur,
                    });
                } else if in_p && !txt.trim().is_empty() {
                    cur_words.push(LyricWord {
                        text: txt,
                        start_ms: cur_line_start,
                        end_ms: cur_line_start + cur_line_dur,
                    });
                }
            }
            Ok(Event::End(ref e)) => match e.name().as_ref() {
                b"s" => in_s = false,
                b"p" => {
                    in_p = false;
                    for i in 0..cur_words.len().saturating_sub(1) {
                        cur_words[i].end_ms = cur_words[i + 1].start_ms;
                    }
                    let full_text = cur_words.iter().map(|w| w.text.as_str()).collect::<String>();
                    if !full_text.trim().is_empty() {
                        lines.push(LyricLine {
                            start_ms: cur_line_start,
                            end_ms: cur_line_start + cur_line_dur,
                            text: full_text.trim().to_string(),
                            vocalist: "v1".into(),
                            words: cur_words.clone(),
                        });
                    }
                }
                _ => {}
            },
            Ok(Event::Eof) => break,
            Err(e) => return Err(MusicError::Parse { msg: e.to_string() }),
            _ => {}
        }
        buf.clear();
    }
    Ok(lines)
}

/// Parses TTML word-level timed text (`<p begin="00:00:12.000" end="00:00:15.400"><span begin="..." end="...">Word</span></p>`)
pub fn parse_ttml_xml(xml: &str) -> Result<Vec<LyricLine>, MusicError> {
    let mut reader = Reader::from_str(xml);
    let mut buf = Vec::new();
    let mut lines = Vec::new();

    let mut cur_start = 0u64;
    let mut cur_end = 0u64;
    let mut cur_words: Vec<LyricWord> = Vec::new();
    let mut span_start = 0u64;
    let mut span_end = 0u64;
    let mut in_p = false;
    let mut in_span = false;

    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(ref e)) => match e.name().as_ref() {
                b"p" => {
                    in_p = true;
                    cur_words.clear();
                    cur_start = attr_str(e, b"begin").map(|s| parse_ttml_time(&s)).unwrap_or(0);
                    cur_end = attr_str(e, b"end").map(|s| parse_ttml_time(&s)).unwrap_or(cur_start + 3000);
                }
                b"span" if in_p => {
                    in_span = true;
                    span_start = attr_str(e, b"begin").map(|s| parse_ttml_time(&s)).unwrap_or(cur_start);
                    span_end = attr_str(e, b"end").map(|s| parse_ttml_time(&s)).unwrap_or(cur_end);
                }
                _ => {}
            },
            Ok(Event::Text(e)) => {
                let txt = e.unescape().unwrap_or_default().to_string();
                if in_span && !txt.is_empty() {
                    cur_words.push(LyricWord {
                        text: txt,
                        start_ms: span_start,
                        end_ms: span_end,
                    });
                }
            }
            Ok(Event::End(ref e)) => match e.name().as_ref() {
                b"span" => in_span = false,
                b"p" => {
                    in_p = false;
                    let text = cur_words.iter().map(|w| w.text.as_str()).collect::<String>();
                    if !text.trim().is_empty() {
                        lines.push(LyricLine {
                            start_ms: cur_start,
                            end_ms: cur_end,
                            text: text.trim().to_string(),
                            vocalist: "v1".into(),
                            words: cur_words.clone(),
                        });
                    }
                }
                _ => {}
            },
            Ok(Event::Eof) => break,
            Err(e) => return Err(MusicError::Parse { msg: e.to_string() }),
            _ => {}
        }
        buf.clear();
    }
    Ok(lines)
}

fn attr_str(e: &quick_xml::events::BytesStart<'_>, key: &[u8]) -> Option<String> {
    e.attributes()
        .flatten()
        .find(|a| a.key.as_ref() == key)
        .and_then(|a| std::str::from_utf8(&a.value).ok().map(|s| s.to_string()))
}

fn attr_u64(e: &quick_xml::events::BytesStart<'_>, key: &[u8]) -> Option<u64> {
    attr_str(e, key)?.parse::<u64>().ok()
}

fn parse_ts_ms(min: &str, sec: &str, frac: &str) -> u64 {
    let m: u64 = min.parse().unwrap_or(0);
    let s: u64 = sec.parse().unwrap_or(0);
    let ms: u64 = if frac.len() == 2 {
        frac.parse::<u64>().unwrap_or(0) * 10
    } else {
        frac.parse::<u64>().unwrap_or(0)
    };
    (m * 60 + s) * 1000 + ms
}

fn parse_ttml_time(raw: &str) -> u64 {
    let cleaned = raw.trim().trim_end_matches('s');
    let parts: Vec<&str> = cleaned.split(':').collect();
    match parts.as_slice() {
        [s] => (s.parse::<f64>().unwrap_or(0.0) * 1000.0) as u64,
        [m, s] => (m.parse::<u64>().unwrap_or(0) * 60_000) + (s.parse::<f64>().unwrap_or(0.0) * 1000.0) as u64,
        [h, m, s] => {
            (h.parse::<u64>().unwrap_or(0) * 3_600_000)
                + (m.parse::<u64>().unwrap_or(0) * 60_000)
                + (s.parse::<f64>().unwrap_or(0.0) * 1000.0) as u64
        }
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ELRC_SAMPLE: &str = "\
[00:05.34]v1: <00:05.348>I <00:05.660>know <00:06.100>warm<00:06.500>er <00:07.310>death<00:07.707>
[00:08.00]v2: <00:08.100>Hello <00:08.600>there<00:09.000>
[00:09.20]bg: <00:09.300>(ooh)<00:09.800>
[00:10.00][bg: <00:10.100>yeah<00:10.400>]
[00:12.50]Plain line without word timing
";

    #[test]
    fn elrc_v1_words_syllables_and_closing_timestamp() {
        let lines = parse_enhanced_lrc(ELRC_SAMPLE);
        assert_eq!(lines.len(), 5);

        let l = &lines[0];
        assert_eq!(l.vocalist, "v1");
        assert_eq!(l.start_ms, 5348);
        assert_eq!(l.end_ms, 7707, "closing timestamp becomes line end");
        assert_eq!(l.text, "I know warmer death");

        let texts: Vec<&str> = l.words.iter().map(|w| w.text.as_str()).collect();
        assert_eq!(texts, vec!["I ", "know ", "warm", "er ", "death"]);
        assert_eq!(l.words[0].start_ms, 5348);
        assert_eq!(l.words[0].end_ms, 5660);
        assert_eq!(l.words[2].end_ms, 6500, "syllable ends where next syllable starts");
        assert_eq!(l.words[4].start_ms, 7310);
        assert_eq!(l.words[4].end_ms, 7707);
    }

    #[test]
    fn elrc_v2_duet_and_bg_roles() {
        let lines = parse_enhanced_lrc(ELRC_SAMPLE);
        assert_eq!(lines[1].vocalist, "v2");
        assert_eq!(lines[1].text, "Hello there");
        assert_eq!(lines[1].end_ms, 9000);
        assert_eq!(lines[2].vocalist, "bg");
        assert_eq!(lines[2].text, "(ooh)");
        assert_eq!(lines[2].end_ms, 9800);
        assert_eq!(lines[3].vocalist, "bg", "bracketed [bg: ...] wrapper");
        assert_eq!(lines[3].text, "yeah");
        assert_eq!(lines[3].end_ms, 10400);
    }

    #[test]
    fn elrc_plain_line_end_backfilled_from_next_line() {
        let input = "[00:01.00]First\n[00:04.00]Second\n";
        let lines = parse_enhanced_lrc(input);
        assert_eq!(lines.len(), 2);
        assert!(lines[0].words.is_empty());
        assert_eq!(lines[0].end_ms, 4000);
        assert_eq!(lines[1].end_ms, 7000, "last line gets default 3s tail from its own start");
    }

    #[test]
    fn elrc_three_digit_fraction_and_garbage_lines_ignored() {
        let input = "[ti:Song]\nnot a lyric\n[01:02.345]v1: <01:02.345>Hi<01:02.900>\n";
        let lines = parse_enhanced_lrc(input);
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0].start_ms, 62_345);
        assert_eq!(lines[0].end_ms, 62_900);
    }

    #[test]
    fn srv3_word_offsets_are_relative_to_line_start() {
        let xml = r#"<?xml version="1.0" encoding="utf-8"?>
<timedtext format="3"><body>
<p t="12000" d="3400"><s t="0">Word </s><s t="420">two</s></p>
<p t="20000" d="1000">Plain &amp; simple</p>
</body></timedtext>"#;
        let lines = parse_srv3_xml(xml).unwrap();
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].start_ms, 12_000);
        assert_eq!(lines[0].end_ms, 15_400);
        assert_eq!(lines[0].text, "Word two");
        assert_eq!(lines[0].words.len(), 2);
        assert_eq!(lines[0].words[0].start_ms, 12_000);
        assert_eq!(lines[0].words[0].end_ms, 12_420);
        assert_eq!(lines[0].words[1].start_ms, 12_420);
        assert_eq!(lines[0].words[1].end_ms, 15_400);
        assert_eq!(lines[1].text, "Plain & simple");
        assert_eq!(lines[1].words.len(), 1);
    }

    #[test]
    fn srv3_malformed_xml_returns_parse_error() {
        let err = parse_srv3_xml("<timedtext><body><p t=\"1\"></body>").err();
        assert!(matches!(err, Some(MusicError::Parse { .. })));
    }

    #[test]
    fn ttml_spans_and_time_formats() {
        let xml = r#"<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
<p begin="00:00:12.000" end="00:00:15.400"><span begin="00:00:12.000" end="00:00:13.000">Hello </span><span begin="00:00:13.000" end="00:00:15.400">world</span></p>
<p begin="1:02.5" end="1:04"><span begin="1:02.5" end="1:04">Short</span></p>
</div></body></tt>"#;
        let lines = parse_ttml_xml(xml).unwrap();
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].start_ms, 12_000);
        assert_eq!(lines[0].end_ms, 15_400);
        assert_eq!(lines[0].text, "Hello world");
        assert_eq!(lines[0].words[1].start_ms, 13_000);
        assert_eq!(lines[1].start_ms, 62_500);
        assert_eq!(lines[1].end_ms, 64_000);
    }

    #[test]
    fn ttml_time_parser_variants() {
        assert_eq!(parse_ttml_time("12.5s"), 12_500);
        assert_eq!(parse_ttml_time("01:02.250"), 62_250);
        assert_eq!(parse_ttml_time("01:01:01.500"), 3_661_500);
        assert_eq!(parse_ttml_time("garbage:::"), 0);
    }
}
