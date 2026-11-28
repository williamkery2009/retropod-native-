use serde::{Deserialize, Serialize};
use thiserror::Error;

#[derive(Debug, Error, uniffi::Error)]
pub enum MusicError {
    #[error("Network error: {msg}")]
    Network { msg: String },
    #[error("Provider error: {msg}")]
    Provider { msg: String },
    #[error("Storage error: {msg}")]
    Storage { msg: String },
    #[error("Audio engine error: {msg}")]
    Audio { msg: String },
    #[error("Parse error: {msg}")]
    Parse { msg: String },
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub duration_ms: u64,
    pub thumbnail_url: String,
    pub local_artwork_path: Option<String>,
    pub is_downloaded: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub track_count: u32,
    pub cover_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct AudioStream {
    pub url: String,
    pub mime_type: String,
    pub bitrate: u32,
    pub is_local_file: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct LyricWord {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct LyricLine {
    pub start_ms: u64,
    pub end_ms: u64,
    pub text: String,
    /// Vocalist role: "v1" (primary left), "v2" (duet right), or "bg" (background vocal)
    pub vocalist: String,
    pub words: Vec<LyricWord>,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct SyncedLyrics {
    pub track_id: String,
    pub source: String,
    pub has_word_sync: bool,
    pub lines: Vec<LyricLine>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PlayerStatus {
    Idle,
    Buffering,
    Playing,
    Paused,
    Ended,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RepeatMode {
    Off,
    All,
    One,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct PlaybackState {
    pub current_track: Option<Track>,
    pub queue: Vec<Track>,
    pub queue_index: u32,
    pub status: PlayerStatus,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub volume: f32,
    pub shuffle_enabled: bool,
    pub repeat_mode: RepeatMode,
    pub is_offline_source: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct DownloadProgress {
    pub track_id: String,
    pub bytes_downloaded: u64,
    pub total_bytes: u64,
    pub completed: bool,
}
