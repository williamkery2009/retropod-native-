pub mod audio;
pub mod cache;
pub mod models;
pub mod providers;

use std::path::Path;
use std::sync::Arc;

use reqwest::Client;

use crate::audio::engine::{AudioEngine, PlaybackObserver};
use crate::cache::manager::CacheManager;
use crate::models::{
    AudioStream, DownloadProgress, MusicError, PlaybackState, Playlist, RepeatMode, SyncedLyrics, Track,
};
use crate::providers::local;
use crate::providers::lyrics::{CompositeLyricsProvider, LyricsProvider};
use crate::providers::music::{CompositeMusicProvider, MusicProvider};

uniffi::setup_scaffolding!();

/// Initializes `ndk-context` with the JavaVM and the application `Context` so `cpal`/Oboe can
/// query `AudioManager`. UniFFI/JNA loads this library with `dlopen`, which never calls
/// `JNI_OnLoad`, so Kotlin must call `NativeBridge.initAndroidContext(context)` after
/// `System.loadLibrary("music_core")` and before creating `MusicCore`.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_retropod_app_core_NativeBridge_initAndroidContext(
    env: jni::JNIEnv,
    _class: jni::objects::JClass,
    context: jni::objects::JObject,
) {
    use std::sync::Once;
    static INIT: Once = Once::new();
    INIT.call_once(|| {
        let Ok(vm) = env.get_java_vm() else { return };
        let Ok(global) = env.new_global_ref(&context) else { return };
        let ctx_ptr = global.as_obj().as_raw() as *mut std::ffi::c_void;
        // The global reference must outlive the process; leak it deliberately.
        std::mem::forget(global);
        unsafe {
            ndk_context::initialize_android_context(
                vm.get_java_vm_pointer() as *mut std::ffi::c_void,
                ctx_ptr,
            );
        }
    });
}

#[uniffi::export(callback_interface)]
pub trait DownloadObserver: Send + Sync {
    fn on_progress(&self, progress: DownloadProgress);
}

#[derive(uniffi::Object)]
pub struct MusicCore {
    music: CompositeMusicProvider,
    lyrics: CompositeLyricsProvider,
    storage_dir: String,
    client: Client,
    cache_cell: tokio::sync::OnceCell<Arc<CacheManager>>,
    engine: AudioEngine,
    /// `(current_index, chosen_next_index)` so shuffle preload and manual "next" agree.
    next_hint: std::sync::Mutex<Option<(usize, usize)>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl MusicCore {
    /// Synchronous constructor: UniFFI 0.28 does not generate Kotlin constructors for async
    /// `new`. SQLite/cache initialisation is deferred to the first call that needs it.
    #[uniffi::constructor]
    pub fn new(
        storage_dir: String,
        piped_instances: Vec<String>,
        invidious_instances: Vec<String>,
        observer: Box<dyn PlaybackObserver>,
    ) -> Result<Arc<Self>, MusicError> {
        let client = Client::builder()
            .user_agent("RetroPod/1.0 (Android)")
            .build()
            .map_err(|e| MusicError::Network { msg: e.to_string() })?;

        let music = CompositeMusicProvider::new(client.clone(), piped_instances, invidious_instances);
        let lyrics = CompositeLyricsProvider::new(client.clone());
        let engine = AudioEngine::new(observer);

        Ok(Arc::new(Self {
            music,
            lyrics,
            storage_dir,
            client,
            cache_cell: tokio::sync::OnceCell::new(),
            engine,
            next_hint: std::sync::Mutex::new(None),
        }))
    }

    pub async fn search(&self, query: String) -> Result<Vec<Track>, MusicError> {
        let mut results = self.music.search(&query).await?;
        if let Ok(cache) = self.cache().await {
            for track in &mut results {
                track.is_downloaded = cache.get_local_audio_path(&track.id).await.is_some();
            }
        }
        Ok(results)
    }

    /// Imports a local FLAC/MP3/M4A/WAV/OGG file, extracts cover art & embedded ELRC tags,
    /// and indexes it into the offline library.
    pub async fn import_local_file(&self, file_path: String) -> Result<Track, MusicError> {
        let art_dir = self.cache().await?.art_dir().to_path_buf();
        let path_clone = file_path.clone();
        let (track, embedded_lyrics) = tokio::task::spawn_blocking(move || {
            local::inspect_local_file(Path::new(&path_clone), &art_dir)
        })
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })??;

        self.cache()
            .await?
            .upsert_local_track(&track, &file_path, embedded_lyrics.as_ref())
            .await?;
        Ok(track)
    }

    /// Scans a device folder (e.g., `/storage/emulated/0/Music`) for FLAC & other audio files,
    /// indexing metadata, artwork, and embedded ELRC lyrics into SQLite.
    pub async fn scan_local_folder(&self, folder_path: String) -> Result<Vec<Track>, MusicError> {
        let art_dir = self.cache().await?.art_dir().to_path_buf();
        let scanned = tokio::task::spawn_blocking(move || {
            local::scan_local_folder(Path::new(&folder_path), &art_dir)
        })
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        let mut imported = Vec::with_capacity(scanned.len());
        let cache = self.cache().await?;
        for (track, path, lyrics) in scanned {
            cache
                .upsert_local_track(&track, &path, lyrics.as_ref())
                .await?;
            imported.push(track);
        }
        Ok(imported)
    }

    pub async fn play_track(&self, track: Track) -> Result<(), MusicError> {
        let stream = self.resolve_stream(&track.id).await?;
        self.engine.load(track, stream);
        Ok(())
    }

    pub async fn play_queue(&self, tracks: Vec<Track>, start_index: u32) -> Result<(), MusicError> {
        if tracks.is_empty() {
            return Ok(());
        }
        let idx = (start_index as usize).min(tracks.len() - 1);
        *self.next_hint.lock().unwrap() = None;
        self.engine.set_queue(tracks.clone(), idx);
        let track = tracks[idx].clone();
        self.play_track(track).await?;
        self.preload_next().await;
        Ok(())
    }

    /// Resolves and preloads the track that will follow the current one, so playback can
    /// advance as soon as the ring buffer drains. Safe to call repeatedly.
    pub async fn preload_next(&self) {
        let st = self.engine.current_state();
        if st.repeat_mode == RepeatMode::One {
            return;
        }
        let Some(next_idx) = self.choose_next_index(&st, true) else { return };
        if let Some(next) = st.queue.get(next_idx).cloned() {
            if let Ok(stream) = self.resolve_stream(&next.id).await {
                self.engine.preload_next(next, stream, next_idx);
            }
        }
    }

    pub async fn next_track(&self) -> Result<(), MusicError> {
        let st = self.engine.current_state();
        if st.queue.is_empty() {
            return Ok(());
        }
        // A manual skip always moves, even from the last item with repeat off.
        let next_idx = self
            .choose_next_index(&st, false)
            .unwrap_or_else(|| (st.queue_index as usize + 1) % st.queue.len());
        self.play_queue_keep_state(st.queue, next_idx).await
    }

    pub async fn prev_track(&self) -> Result<(), MusicError> {
        let st = self.engine.current_state();
        if st.queue.is_empty() {
            return Ok(());
        }
        if st.position_ms > 3000 {
            self.engine.seek(0);
            return Ok(());
        }
        let prev_idx = if st.queue_index == 0 {
            st.queue.len() - 1
        } else {
            (st.queue_index as usize) - 1
        };
        self.play_queue_keep_state(st.queue, prev_idx).await
    }

    /// Priority order: (1) SQLite cache -> (2) Embedded ELRC/LRC tags or sidecar file -> (3) Online providers.
    pub async fn get_lyrics(&self, track: Track) -> Result<SyncedLyrics, MusicError> {
        let cache = self.cache().await.ok();
        if let Some(cached) = match &cache {
            Some(c) => c.get_cached_lyrics(&track.id).await,
            None => None,
        } {
            return Ok(cached);
        }
        let local_path = match &cache {
            Some(c) => c.get_local_audio_path(&track.id).await,
            None => None,
        };
        if let Some(local_path) = local_path {
            let tid = track.id.clone();
            if let Ok(Some(embedded)) = tokio::task::spawn_blocking(move || {
                local::extract_embedded_or_sidecar_lyrics(&local_path, &tid)
            })
            .await
            {
                if let Some(c) = &cache {
                    let _ = c.save_lyrics(&embedded).await;
                }
                return Ok(embedded);
            }
        }
        let fetched = self.lyrics.fetch_lyrics(&track).await?;
        if let Some(c) = &cache {
            let _ = c.save_lyrics(&fetched).await;
        }
        Ok(fetched)
    }

    pub async fn download_track(
        &self,
        track: Track,
        progress_observer: Box<dyn DownloadObserver>,
    ) -> Result<(), MusicError> {
        let stream = self.music.get_audio_stream(&track.id).await?;
        let lyrics = self.lyrics.fetch_lyrics(&track).await.ok();
        self.cache()
            .await?
            .download_track(&track, &stream.url, lyrics.as_ref(), |p| {
                progress_observer.on_progress(p);
            })
            .await?;
        Ok(())
    }

    pub async fn delete_download(&self, track_id: String) -> Result<(), MusicError> {
        self.cache().await?.delete_download(&track_id).await
    }

    pub async fn get_downloaded_tracks(&self) -> Result<Vec<Track>, MusicError> {
        self.cache().await?.get_downloaded_tracks().await
    }

    pub async fn create_playlist(&self, id: String, name: String) -> Result<Playlist, MusicError> {
        self.cache().await?.create_playlist(&id, &name).await
    }

    pub async fn add_track_to_playlist(
        &self,
        playlist_id: String,
        track: Track,
    ) -> Result<(), MusicError> {
        self.cache().await?.add_track_to_playlist(&playlist_id, &track).await
    }

    pub async fn remove_track_from_playlist(
        &self,
        playlist_id: String,
        track_id: String,
    ) -> Result<(), MusicError> {
        self.cache().await?.remove_track_from_playlist(&playlist_id, &track_id).await
    }

    pub async fn get_playlist_tracks(&self, playlist_id: String) -> Result<Vec<Track>, MusicError> {
        self.cache().await?.get_playlist_tracks(&playlist_id).await
    }

    pub async fn get_playlists(&self) -> Result<Vec<Playlist>, MusicError> {
        self.cache().await?.get_playlists().await
    }

    pub fn play(&self) { self.engine.play(); }
    pub fn pause(&self) { self.engine.pause(); }
    pub fn seek_to(&self, position_ms: u64) { self.engine.seek(position_ms); }
    pub fn set_volume(&self, volume: f32) { self.engine.set_volume(volume); }
    pub fn toggle_shuffle(&self) { self.engine.toggle_shuffle(); }
    pub fn cycle_repeat(&self) { self.engine.cycle_repeat(); }
    pub fn get_state(&self) -> PlaybackState { self.engine.current_state() }
}

impl MusicCore {
    async fn cache(&self) -> Result<&Arc<CacheManager>, MusicError> {
        self.cache_cell
            .get_or_try_init(|| async {
                CacheManager::init(&self.storage_dir, self.client.clone())
                    .await
                    .map(Arc::new)
            })
            .await
    }

    /// Re-targets the queue at `idx` without resetting shuffle/repeat flags.
    async fn play_queue_keep_state(&self, queue: Vec<Track>, idx: usize) -> Result<(), MusicError> {
        let idx = idx.min(queue.len().saturating_sub(1));
        *self.next_hint.lock().unwrap() = None;
        self.engine.set_queue(queue.clone(), idx);
        self.play_track(queue[idx].clone()).await?;
        self.preload_next().await;
        Ok(())
    }

    /// Picks the next queue index. `peek` remembers a shuffle choice so the preloaded track and
    /// a later manual "next" are the same song. Returns `None` at the end with repeat off.
    fn choose_next_index(&self, st: &PlaybackState, peek: bool) -> Option<usize> {
        let len = st.queue.len();
        if len == 0 {
            return None;
        }
        let cur = st.queue_index as usize;
        if let Some((from, to)) = *self.next_hint.lock().unwrap() {
            if from == cur && to < len {
                return Some(to);
            }
        }
        let pick = if st.shuffle_enabled && len > 1 {
            use rand::Rng;
            let mut rng = rand::thread_rng();
            loop {
                let candidate = rng.gen_range(0..len);
                if candidate != cur {
                    break Some(candidate);
                }
            }
        } else if cur + 1 < len {
            Some(cur + 1)
        } else if st.repeat_mode == RepeatMode::All {
            Some(0)
        } else {
            None
        };
        if peek {
            if let Some(n) = pick {
                *self.next_hint.lock().unwrap() = Some((cur, n));
            }
        }
        pick
    }

    async fn resolve_stream(&self, track_id: &str) -> Result<AudioStream, MusicError> {
        let local = match self.cache().await {
            Ok(c) => c.get_local_audio_path(track_id).await,
            Err(_) => None,
        };
        if let Some(local_path) = local {
            let mime = match local_path.extension().and_then(|e| e.to_str()) {
                Some("flac") => "audio/flac",
                Some("mp3") => "audio/mpeg",
                Some("wav") => "audio/wav",
                Some("ogg") | Some("opus") => "audio/ogg",
                _ => "audio/mp4",
            };
            Ok(AudioStream {
                url: local_path.to_string_lossy().to_string(),
                mime_type: mime.into(),
                bitrate: 0,
                is_local_file: true,
            })
        } else {
            self.music.get_audio_stream(track_id).await
        }
    }
}
