use std::path::{Path, PathBuf};

use futures_util::StreamExt;
use reqwest::Client;
use sqlx::{sqlite::SqliteConnectOptions, Row, SqlitePool};
use tokio::io::AsyncWriteExt;

use crate::models::{DownloadProgress, MusicError, Playlist, SyncedLyrics, Track};

pub struct CacheManager {
    pool: SqlitePool,
    audio_dir: PathBuf,
    art_dir: PathBuf,
    client: Client,
}

impl CacheManager {
    pub async fn init(storage_dir: &str, client: Client) -> Result<Self, MusicError> {
        let base = PathBuf::from(storage_dir);
        let audio_dir = base.join("audio");
        let art_dir = base.join("artwork");
        tokio::fs::create_dir_all(&audio_dir)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        tokio::fs::create_dir_all(&art_dir)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        let db_path = base.join("retropod.db");
        let opts = SqliteConnectOptions::new()
            .filename(&db_path)
            .create_if_missing(true);
        let pool = SqlitePool::connect_with(opts)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        sqlx::query(
            r#"
            CREATE TABLE IF NOT EXISTS tracks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT,
                duration_ms INTEGER NOT NULL,
                thumbnail_url TEXT NOT NULL,
                audio_path TEXT,
                artwork_path TEXT,
                downloaded_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
            );
            CREATE TABLE IF NOT EXISTS lyrics (
                track_id TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL DEFAULT (strftime('%s','now'))
            );
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                playlist_id TEXT NOT NULL,
                track_id TEXT NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, track_id)
            );
            "#,
        )
        .execute(&pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        Ok(Self {
            pool,
            audio_dir,
            art_dir,
            client,
        })
    }

    pub fn art_dir(&self) -> &Path {
        &self.art_dir
    }

    /// Persists an imported local FLAC/MP3/M4A file and its embedded ELRC lyrics into SQLite.
    pub async fn upsert_local_track(
        &self,
        track: &Track,
        audio_path: &str,
        lyrics: Option<&SyncedLyrics>,
    ) -> Result<(), MusicError> {
        sqlx::query(
            r#"
            INSERT OR REPLACE INTO tracks
            (id, title, artist, album, duration_ms, thumbnail_url, audio_path, artwork_path)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            "#,
        )
        .bind(&track.id)
        .bind(&track.title)
        .bind(&track.artist)
        .bind(&track.album)
        .bind(track.duration_ms as i64)
        .bind(&track.thumbnail_url)
        .bind(audio_path)
        .bind(&track.local_artwork_path)
        .execute(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        if let Some(l) = lyrics {
            let _ = self.save_lyrics(l).await;
        }
        Ok(())
    }

    pub async fn get_local_audio_path(&self, track_id: &str) -> Option<PathBuf> {
        let row: Option<(Option<String>,)> =
            sqlx::query_as("SELECT audio_path FROM tracks WHERE id = ?")
                .bind(track_id)
                .fetch_optional(&self.pool)
                .await
                .ok()?;

        let path = PathBuf::from(row?.0?);
        if path.exists() { Some(path) } else { None }
    }

    pub async fn get_downloaded_tracks(&self) -> Result<Vec<Track>, MusicError> {
        let rows = sqlx::query(
            "SELECT id, title, artist, album, duration_ms, thumbnail_url, artwork_path FROM tracks WHERE audio_path IS NOT NULL ORDER BY downloaded_at DESC",
        )
        .fetch_all(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        Ok(rows
            .into_iter()
            .map(|r| Track {
                id: r.get("id"),
                title: r.get("title"),
                artist: r.get("artist"),
                album: r.get("album"),
                duration_ms: r.get::<i64, _>("duration_ms").max(0) as u64,
                thumbnail_url: r.get("thumbnail_url"),
                local_artwork_path: r.get("artwork_path"),
                is_downloaded: true,
            })
            .collect())
    }

    pub async fn delete_download(&self, track_id: &str) -> Result<(), MusicError> {
        if let Some(path) = self.get_local_audio_path(track_id).await {
            // Only delete files managed inside app's internal audio_dir (never delete user's external FLACs)
            if path.starts_with(&self.audio_dir) {
                let _ = tokio::fs::remove_file(path).await;
            }
        }
        sqlx::query("UPDATE tracks SET audio_path = NULL WHERE id = ?")
            .bind(track_id)
            .execute(&self.pool)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub async fn save_lyrics(&self, lyrics: &SyncedLyrics) -> Result<(), MusicError> {
        let json = serde_json::to_string(lyrics).map_err(|e| MusicError::Parse { msg: e.to_string() })?;
        sqlx::query("INSERT OR REPLACE INTO lyrics (track_id, payload_json) VALUES (?, ?)")
            .bind(&lyrics.track_id)
            .bind(json)
            .execute(&self.pool)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub async fn get_cached_lyrics(&self, track_id: &str) -> Option<SyncedLyrics> {
        let row: Option<(String,)> = sqlx::query_as("SELECT payload_json FROM lyrics WHERE track_id = ?")
            .bind(track_id)
            .fetch_optional(&self.pool)
            .await
            .ok()?;
        serde_json::from_str(&row?.0).ok()
    }

    pub async fn create_playlist(&self, id: &str, name: &str) -> Result<Playlist, MusicError> {
        sqlx::query("INSERT OR REPLACE INTO playlists (id, name) VALUES (?, ?)")
            .bind(id)
            .bind(name)
            .execute(&self.pool)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        Ok(Playlist {
            id: id.to_string(),
            name: name.to_string(),
            track_count: 0,
            cover_url: None,
        })
    }

    pub async fn add_track_to_playlist(
        &self,
        playlist_id: &str,
        track: &Track,
    ) -> Result<(), MusicError> {
        sqlx::query(
            r#"
            INSERT INTO tracks (id, title, artist, album, duration_ms, thumbnail_url, audio_path, artwork_path)
            VALUES (?, ?, ?, ?, ?, ?, NULL, ?)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title,
                artist = excluded.artist,
                thumbnail_url = excluded.thumbnail_url
            "#,
        )
        .bind(&track.id)
        .bind(&track.title)
        .bind(&track.artist)
        .bind(&track.album)
        .bind(track.duration_ms as i64)
        .bind(&track.thumbnail_url)
        .bind(&track.local_artwork_path)
        .execute(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        let count: (i64,) =
            sqlx::query_as("SELECT COUNT(*) FROM playlist_tracks WHERE playlist_id = ?")
                .bind(playlist_id)
                .fetch_one(&self.pool)
                .await
                .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        sqlx::query(
            "INSERT OR REPLACE INTO playlist_tracks (playlist_id, track_id, position) VALUES (?, ?, ?)",
        )
        .bind(playlist_id)
        .bind(&track.id)
        .bind(count.0)
        .execute(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub async fn remove_track_from_playlist(
        &self,
        playlist_id: &str,
        track_id: &str,
    ) -> Result<(), MusicError> {
        sqlx::query("DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id = ?")
            .bind(playlist_id)
            .bind(track_id)
            .execute(&self.pool)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub async fn get_playlist_tracks(&self, playlist_id: &str) -> Result<Vec<Track>, MusicError> {
        let rows = sqlx::query(
            r#"
            SELECT t.id, t.title, t.artist, t.album, t.duration_ms, t.thumbnail_url, t.audio_path, t.artwork_path
            FROM playlist_tracks pt
            INNER JOIN tracks t ON pt.track_id = t.id
            WHERE pt.playlist_id = ?
            ORDER BY pt.position ASC
            "#,
        )
        .bind(playlist_id)
        .fetch_all(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        Ok(rows
            .into_iter()
            .map(|r| {
                let audio_path: Option<String> = r.get("audio_path");
                let is_downloaded = audio_path
                    .as_deref()
                    .map(|p| Path::new(p).exists())
                    .unwrap_or(false);
                Track {
                    id: r.get("id"),
                    title: r.get("title"),
                    artist: r.get("artist"),
                    album: r.get("album"),
                    duration_ms: r.get::<i64, _>("duration_ms").max(0) as u64,
                    thumbnail_url: r.get("thumbnail_url"),
                    local_artwork_path: r.get("artwork_path"),
                    is_downloaded,
                }
            })
            .collect())
    }

    pub async fn get_playlists(&self) -> Result<Vec<Playlist>, MusicError> {
        let rows = sqlx::query(
            r#"
            SELECT p.id, p.name, COUNT(pt.track_id) as cnt
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON p.id = pt.playlist_id
            GROUP BY p.id
            ORDER BY p.created_at DESC
            "#,
        )
        .fetch_all(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        Ok(rows
            .into_iter()
            .map(|r| Playlist {
                id: r.get("id"),
                name: r.get("name"),
                track_count: r.get::<i64, _>("cnt").max(0) as u32,
                cover_url: None,
            })
            .collect())
    }

    pub async fn download_track<F>(
        &self,
        track: &Track,
        stream_url: &str,
        lyrics: Option<&SyncedLyrics>,
        mut on_progress: F,
    ) -> Result<PathBuf, MusicError>
    where
        F: FnMut(DownloadProgress),
    {
        let audio_path = self.audio_dir.join(format!("{}.m4a", track.id));
        self.stream_to_file(stream_url, &audio_path, &track.id, &mut on_progress)
            .await?;

        let art_path = self.art_dir.join(format!("{}.jpg", track.id));
        let art_saved = if !track.thumbnail_url.is_empty() {
            self.stream_simple(&track.thumbnail_url, &art_path).await.is_ok()
        } else {
            false
        };

        sqlx::query(
            r#"
            INSERT OR REPLACE INTO tracks
            (id, title, artist, album, duration_ms, thumbnail_url, audio_path, artwork_path)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            "#,
        )
        .bind(&track.id)
        .bind(&track.title)
        .bind(&track.artist)
        .bind(&track.album)
        .bind(track.duration_ms as i64)
        .bind(&track.thumbnail_url)
        .bind(audio_path.to_string_lossy().to_string())
        .bind(art_saved.then(|| art_path.to_string_lossy().to_string()))
        .execute(&self.pool)
        .await
        .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        if let Some(l) = lyrics {
            let _ = self.save_lyrics(l).await;
        }
        Ok(audio_path)
    }

    async fn stream_to_file<F>(
        &self,
        url: &str,
        dest: &Path,
        track_id: &str,
        on_progress: &mut F,
    ) -> Result<(), MusicError>
    where
        F: FnMut(DownloadProgress),
    {
        let resp = self
            .client
            .get(url)
            .send()
            .await
            .map_err(|e| MusicError::Network { msg: e.to_string() })?;
        let total = resp.content_length().unwrap_or(0);
        let mut stream = resp.bytes_stream();

        let mut file = tokio::fs::File::create(dest)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;

        let mut downloaded = 0u64;
        while let Some(chunk) = stream.next().await {
            let data = chunk.map_err(|e| MusicError::Network { msg: e.to_string() })?;
            file.write_all(&data)
                .await
                .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
            downloaded += data.len() as u64;
            on_progress(DownloadProgress {
                track_id: track_id.to_string(),
                bytes_downloaded: downloaded,
                total_bytes: total,
                completed: false,
            });
        }
        file.flush()
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })?;
        on_progress(DownloadProgress {
            track_id: track_id.to_string(),
            bytes_downloaded: downloaded,
            total_bytes: total.max(downloaded),
            completed: true,
        });
        Ok(())
    }

    async fn stream_simple(&self, url: &str, dest: &Path) -> Result<(), MusicError> {
        let bytes = self
            .client
            .get(url)
            .send()
            .await
            .map_err(|e| MusicError::Network { msg: e.to_string() })?
            .bytes()
            .await
            .map_err(|e| MusicError::Network { msg: e.to_string() })?;
        tokio::fs::write(dest, bytes)
            .await
            .map_err(|e| MusicError::Storage { msg: e.to_string() })
    }
}
