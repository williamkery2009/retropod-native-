use std::collections::hash_map::DefaultHasher;
use std::hash::{Hash, Hasher};
use std::path::Path;

use lofty::file::{AudioFile, TaggedFileExt};
use lofty::prelude::{Accessor, ItemKey};
use lofty::probe::Probe;
use walkdir::WalkDir;

use crate::models::{MusicError, SyncedLyrics, Track};
use crate::providers::lyrics::parse_enhanced_lrc;

const SUPPORTED_EXTS: &[&str] = &["flac", "mp3", "m4a", "aac", "ogg", "opus", "wav", "alac"];

/// Inspects a local audio file (FLAC, MP3, M4A, OGG, WAV, etc.), extracts metadata,
/// caches any embedded cover art, and parses embedded Enhanced LRC (ELRC) or LRC tags
/// (with automatic sidecar `.elrc`/`.lrc` fallback).
pub fn inspect_local_file(
    file_path: &Path,
    art_dir: &Path,
) -> Result<(Track, Option<SyncedLyrics>), MusicError> {
    if !file_path.exists() {
        return Err(MusicError::Storage {
            msg: format!("File not found: {}", file_path.display()),
        });
    }

    let tagged_file = Probe::open(file_path)
        .map_err(|e| MusicError::Parse { msg: e.to_string() })?
        .read()
        .map_err(|e| MusicError::Parse { msg: e.to_string() })?;

    let props = tagged_file.properties();
    let duration_ms = props.duration().as_millis() as u64;

    let tag = tagged_file.primary_tag().or_else(|| tagged_file.first_tag());
    let file_stem = file_path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("Unknown Track")
        .to_string();

    let title = tag
        .and_then(|t| t.title().map(|s| s.into_owned()))
        .filter(|s| !s.is_empty())
        .unwrap_or(file_stem);
    let artist = tag
        .and_then(|t| t.artist().map(|s| s.into_owned()))
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "Unknown Artist".to_string());
    let album = tag
        .and_then(|t| t.album().map(|s| s.into_owned()))
        .filter(|s| !s.is_empty());

    let track_id = make_local_track_id(file_path);

    // Extract embedded cover art (FLAC PICTURE block, ID3 APIC, MP4 covr)
    let local_artwork_path = tag
        .and_then(|t| t.pictures().first())
        .and_then(|pic| {
            let dest = art_dir.join(format!("{track_id}.jpg"));
            std::fs::write(&dest, pic.data()).ok()?;
            Some(dest.to_string_lossy().to_string())
        });

    let synced_lyrics = extract_embedded_or_sidecar_lyrics(file_path, &track_id);

    let track = Track {
        id: track_id,
        title,
        artist,
        album,
        duration_ms,
        thumbnail_url: String::new(),
        local_artwork_path,
        is_downloaded: true,
    };

    Ok((track, synced_lyrics))
}

/// Extracts embedded ELRC / LRC lyrics from FLAC Vorbis Comments (`LYRICS`, `SYNCEDLYRICS`,
/// `UNSYNCEDLYRICS`), ID3v2 (`USLT`, `TXXX`), or MP4 (`©lyr`), falling back to sidecar `.elrc`/`.lrc`.
pub fn extract_embedded_or_sidecar_lyrics(
    file_path: &Path,
    track_id: &str,
) -> Option<SyncedLyrics> {
    if let Ok(tagged) = Probe::open(file_path).and_then(|p| p.read()) {
        for tag in tagged.tags() {
            // Check standard Lyrics key first (covers FLAC LYRICS, ID3 USLT, MP4 ©lyr)
            if let Some(raw) = tag.get_string(&ItemKey::Lyrics) {
                if let Some(parsed) = build_synced_from_raw(track_id, raw, "Embedded Tag") {
                    return Some(parsed);
                }
            }
            // Check custom Vorbis / TXXX lyric keys (SYNCEDLYRICS, ELRC, UNSYNCEDLYRICS)
            for item in tag.items() {
                if let ItemKey::Unknown(ref key) = item.key() {
                    let upper = key.to_ascii_uppercase();
                    if upper.contains("LYRIC") || upper == "ELRC" || upper == "LRC" {
                        if let Some(raw) = item.value().text() {
                            if let Some(parsed) =
                                build_synced_from_raw(track_id, raw, "Embedded ELRC")
                            {
                                return Some(parsed);
                            }
                        }
                    }
                }
            }
        }
    }

    // Fallback: check sidecar `<track>.elrc` or `<track>.lrc` next to the audio file
    for ext in ["elrc", "lrc"] {
        let sidecar = file_path.with_extension(ext);
        if let Ok(raw) = std::fs::read_to_string(&sidecar) {
            if let Some(parsed) = build_synced_from_raw(track_id, &raw, "Local Sidecar LRC") {
                return Some(parsed);
            }
        }
    }

    None
}

/// Recursively scans a folder for FLAC and other local audio files.
pub fn scan_local_folder(
    folder: &Path,
    art_dir: &Path,
) -> Vec<(Track, String, Option<SyncedLyrics>)> {
    let mut results = Vec::new();
    for entry in WalkDir::new(folder).follow_links(true).into_iter().flatten() {
        if !entry.file_type().is_file() {
            continue;
        }
        let path = entry.path();
        let ext = path
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| e.to_ascii_lowercase())
            .unwrap_or_default();
        if !SUPPORTED_EXTS.contains(&ext.as_str()) {
            continue;
        }
        if let Ok((track, lyrics)) = inspect_local_file(path, art_dir) {
            results.push((track, path.to_string_lossy().to_string(), lyrics));
        }
    }
    results
}

fn build_synced_from_raw(track_id: &str, raw: &str, source: &str) -> Option<SyncedLyrics> {
    let lines = parse_enhanced_lrc(raw);
    if lines.is_empty() {
        return None;
    }
    let has_word_sync = lines.iter().any(|l| !l.words.is_empty());
    Some(SyncedLyrics {
        track_id: track_id.to_string(),
        source: if has_word_sync {
            format!("{source} (Word-Synced)")
        } else {
            source.to_string()
        },
        has_word_sync,
        lines,
    })
}

fn make_local_track_id(path: &Path) -> String {
    let mut hasher = DefaultHasher::new();
    path.to_string_lossy().hash(&mut hasher);
    format!("local_{:016x}", hasher.finish())
}
