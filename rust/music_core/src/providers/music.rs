use async_trait::async_trait;
use reqwest::Client;
use serde::Deserialize;
use serde_json::json;

use crate::models::{AudioStream, MusicError, Track};

#[async_trait]
pub trait MusicProvider: Send + Sync {
    async fn search(&self, query: &str) -> Result<Vec<Track>, MusicError>;
    async fn get_audio_stream(&self, video_id: &str) -> Result<AudioStream, MusicError>;
}

/// Direct YouTube Music InnerTube (WEB_REMIX + ANDROID_MUSIC) provider
pub struct InnerTubeProvider {
    client: Client,
}

impl InnerTubeProvider {
    pub fn new(client: Client) -> Self {
        Self { client }
    }
}

#[async_trait]
impl MusicProvider for InnerTubeProvider {
    async fn search(&self, query: &str) -> Result<Vec<Track>, MusicError> {
        let body = json!({
            "query": query,
            "params": "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D", // Songs filter
            "context": {
                "client": {
                    "clientName": "WEB_REMIX",
                    "clientVersion": "1.20241001.01.00",
                    "hl": "en",
                    "gl": "US"
                }
            }
        });

        let resp = self
            .client
            .post("https://music.youtube.com/youtubei/v1/search")
            .header("Origin", "https://music.youtube.com")
            .json(&body)
            .send()
            .await
            .map_err(|e| MusicError::Network { msg: e.to_string() })?;

        let raw: serde_json::Value = resp
            .json()
            .await
            .map_err(|e| MusicError::Parse { msg: e.to_string() })?;

        let mut tracks = Vec::new();
        if let Some(tabs) = raw["contents"]["tabbedSearchResultsRenderer"]["tabs"].as_array() {
            if let Some(sections) = tabs
                .first()
                .and_then(|t| t["tabRenderer"]["content"]["sectionListRenderer"]["contents"].as_array())
            {
                for section in sections {
                    if let Some(items) = section["musicShelfRenderer"]["contents"].as_array() {
                        for item in items {
                            let r = &item["musicResponsiveListItemRenderer"];
                            let Some(video_id) = r["playlistItemData"]["videoId"].as_str() else {
                                continue;
                            };
                            let title = r["flexColumns"][0]
                                ["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"][0]
                                ["text"]
                                .as_str()
                                .unwrap_or("Untitled");
                            let subtitle_runs = r["flexColumns"][1]
                                ["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"]
                                .as_array();
                            let artist = subtitle_runs
                                .and_then(|runs| runs.first())
                                .and_then(|v| v["text"].as_str())
                                .unwrap_or("Unknown Artist");
                            let duration_ms = subtitle_runs
                                .and_then(|runs| runs.last())
                                .and_then(|v| v["text"].as_str())
                                .map(parse_duration_str)
                                .unwrap_or(0);
                            let thumb = r["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]
                                ["thumbnails"]
                                .as_array()
                                .and_then(|a| a.last())
                                .and_then(|t| t["url"].as_str())
                                .unwrap_or("");

                            tracks.push(Track {
                                id: video_id.to_string(),
                                title: title.to_string(),
                                artist: artist.to_string(),
                                album: None,
                                duration_ms,
                                thumbnail_url: thumb.to_string(),
                                local_artwork_path: None,
                                is_downloaded: false,
                            });
                        }
                    }
                }
            }
        }
        Ok(tracks)
    }

    async fn get_audio_stream(&self, video_id: &str) -> Result<AudioStream, MusicError> {
        let body = json!({
            "videoId": video_id,
            "contentCheckOk": true,
            "racyCheckOk": true,
            "context": {
                "client": {
                    "clientName": "ANDROID_MUSIC",
                    "clientVersion": "7.21.50",
                    "androidSdkVersion": 34
                }
            }
        });

        let resp = self
            .client
            .post("https://music.youtube.com/youtubei/v1/player")
            .json(&body)
            .send()
            .await
            .map_err(|e| MusicError::Network { msg: e.to_string() })?;

        let raw: serde_json::Value = resp
            .json()
            .await
            .map_err(|e| MusicError::Parse { msg: e.to_string() })?;

        let formats = raw["streamingData"]["adaptiveFormats"]
            .as_array()
            .ok_or_else(|| MusicError::Provider {
                msg: "Missing adaptiveFormats in InnerTube response".into(),
            })?;

        // Prefer AAC/MP4 for broadest Symphonia compatibility, falling back to Opus/WebM
        formats
            .iter()
            .filter(|f| f["mimeType"].as_str().unwrap_or("").starts_with("audio/"))
            .filter_map(|f| {
                Some(AudioStream {
                    url: f["url"].as_str()?.to_string(),
                    mime_type: f["mimeType"].as_str()?.to_string(),
                    bitrate: f["bitrate"].as_u64().unwrap_or(0) as u32,
                    is_local_file: false,
                })
            })
            .max_by_key(|s| {
                let mp4_bonus = if s.mime_type.contains("mp4") { 1_000_000 } else { 0 };
                mp4_bonus + s.bitrate
            })
            .ok_or_else(|| MusicError::Provider {
                msg: "No playable audio stream in InnerTube response".into(),
            })
    }
}

/// Piped API fallback provider with automatic instance rotation
pub struct PipedProvider {
    client: Client,
    instances: Vec<String>,
}

#[derive(Deserialize)]
struct PipedSearchResponse {
    items: Vec<PipedItem>,
}

#[derive(Deserialize)]
struct PipedItem {
    url: Option<String>,
    title: Option<String>,
    #[serde(rename = "uploaderName")]
    uploader_name: Option<String>,
    thumbnail: Option<String>,
    duration: Option<i64>,
}

#[derive(Deserialize)]
struct PipedStreamsResponse {
    #[serde(rename = "audioStreams")]
    audio_streams: Vec<PipedAudioStream>,
}

#[derive(Deserialize)]
struct PipedAudioStream {
    url: String,
    #[serde(rename = "mimeType")]
    mime_type: String,
    bitrate: u32,
}

impl PipedProvider {
    pub fn new(client: Client, instances: Vec<String>) -> Self {
        Self { client, instances }
    }
}

#[async_trait]
impl MusicProvider for PipedProvider {
    async fn search(&self, query: &str) -> Result<Vec<Track>, MusicError> {
        for base in &self.instances {
            let url = format!("{base}/search?q={}&filter=music_songs", encode_query(query));
            if let Ok(resp) = self.client.get(&url).send().await {
                if let Ok(data) = resp.json::<PipedSearchResponse>().await {
                    let tracks = data
                        .items
                        .into_iter()
                        .filter_map(|item| {
                            let id = item.url?.split("v=").nth(1)?.to_string();
                            Some(Track {
                                id,
                                title: item.title.unwrap_or_default(),
                                artist: item.uploader_name.unwrap_or_else(|| "Unknown".into()),
                                album: None,
                                duration_ms: item.duration.unwrap_or(0).max(0) as u64 * 1000,
                                thumbnail_url: item.thumbnail.unwrap_or_default(),
                                local_artwork_path: None,
                                is_downloaded: false,
                            })
                        })
                        .collect();
                    return Ok(tracks);
                }
            }
        }
        Err(MusicError::Provider {
            msg: "All Piped instances failed".into(),
        })
    }

    async fn get_audio_stream(&self, video_id: &str) -> Result<AudioStream, MusicError> {
        for base in &self.instances {
            let url = format!("{base}/streams/{video_id}");
            if let Ok(resp) = self.client.get(&url).send().await {
                if let Ok(data) = resp.json::<PipedStreamsResponse>().await {
                    if let Some(best) = data.audio_streams.into_iter().max_by_key(|s| {
                        let mp4_bonus = if s.mime_type.contains("mp4") { 1_000_000 } else { 0 };
                        mp4_bonus + s.bitrate
                    }) {
                        return Ok(AudioStream {
                            url: best.url,
                            mime_type: best.mime_type,
                            bitrate: best.bitrate,
                            is_local_file: false,
                        });
                    }
                }
            }
        }
        Err(MusicError::Provider {
            msg: format!("Piped failed to resolve {video_id}"),
        })
    }
}

/// Invidious API secondary fallback provider
pub struct InvidiousProvider {
    client: Client,
    instances: Vec<String>,
}

#[derive(Deserialize)]
struct InvidiousVideo {
    #[serde(rename = "videoId")]
    video_id: String,
    title: String,
    author: String,
    #[serde(rename = "lengthSeconds")]
    length_seconds: Option<u64>,
    #[serde(rename = "videoThumbnails")]
    thumbnails: Option<Vec<InvidiousThumb>>,
}

#[derive(Deserialize)]
struct InvidiousThumb {
    url: String,
}

#[derive(Deserialize)]
struct InvidiousStreamResp {
    #[serde(rename = "adaptiveFormats")]
    adaptive_formats: Vec<InvidiousFormat>,
}

#[derive(Deserialize)]
struct InvidiousFormat {
    url: String,
    #[serde(rename = "type")]
    mime_type: String,
    bitrate: Option<String>,
}

impl InvidiousProvider {
    pub fn new(client: Client, instances: Vec<String>) -> Self {
        Self { client, instances }
    }
}

#[async_trait]
impl MusicProvider for InvidiousProvider {
    async fn search(&self, query: &str) -> Result<Vec<Track>, MusicError> {
        for base in &self.instances {
            let url = format!("{base}/api/v1/search?q={}&type=video", encode_query(query));
            if let Ok(resp) = self.client.get(&url).send().await {
                if let Ok(list) = resp.json::<Vec<InvidiousVideo>>().await {
                    return Ok(list
                        .into_iter()
                        .map(|v| Track {
                            id: v.video_id,
                            title: v.title,
                            artist: v.author,
                            album: None,
                            duration_ms: v.length_seconds.unwrap_or(0) * 1000,
                            thumbnail_url: v
                                .thumbnails
                                .and_then(|t| t.into_iter().next())
                                .map(|t| t.url)
                                .unwrap_or_default(),
                            local_artwork_path: None,
                            is_downloaded: false,
                        })
                        .collect());
                }
            }
        }
        Err(MusicError::Provider {
            msg: "All Invidious instances failed".into(),
        })
    }

    async fn get_audio_stream(&self, video_id: &str) -> Result<AudioStream, MusicError> {
        for base in &self.instances {
            let url = format!("{base}/api/v1/videos/{video_id}");
            if let Ok(resp) = self.client.get(&url).send().await {
                if let Ok(data) = resp.json::<InvidiousStreamResp>().await {
                    if let Some(best) = data
                        .adaptive_formats
                        .into_iter()
                        .filter(|f| f.mime_type.starts_with("audio/"))
                        .max_by_key(|f| f.bitrate.as_deref().and_then(|b| b.parse::<u32>().ok()).unwrap_or(0))
                    {
                        return Ok(AudioStream {
                            url: best.url,
                            mime_type: best.mime_type,
                            bitrate: best.bitrate.as_deref().and_then(|b| b.parse().ok()).unwrap_or(0),
                            is_local_file: false,
                        });
                    }
                }
            }
        }
        Err(MusicError::Provider {
            msg: format!("Invidious failed to resolve {video_id}"),
        })
    }
}

/// Composite provider with InnerTube -> Piped -> Invidious failover chain
pub struct CompositeMusicProvider {
    innertube: InnerTubeProvider,
    piped: PipedProvider,
    invidious: InvidiousProvider,
}

impl CompositeMusicProvider {
    pub fn new(client: Client, piped_instances: Vec<String>, invidious_instances: Vec<String>) -> Self {
        Self {
            innertube: InnerTubeProvider::new(client.clone()),
            piped: PipedProvider::new(client.clone(), piped_instances),
            invidious: InvidiousProvider::new(client, invidious_instances),
        }
    }
}

#[async_trait]
impl MusicProvider for CompositeMusicProvider {
    async fn search(&self, query: &str) -> Result<Vec<Track>, MusicError> {
        if let Ok(list) = self.innertube.search(query).await {
            if !list.is_empty() {
                return Ok(list);
            }
        }
        if let Ok(list) = self.piped.search(query).await {
            if !list.is_empty() {
                return Ok(list);
            }
        }
        self.invidious.search(query).await
    }

    async fn get_audio_stream(&self, video_id: &str) -> Result<AudioStream, MusicError> {
        if let Ok(stream) = self.innertube.get_audio_stream(video_id).await {
            return Ok(stream);
        }
        if let Ok(stream) = self.piped.get_audio_stream(video_id).await {
            return Ok(stream);
        }
        self.invidious.get_audio_stream(video_id).await
    }
}

fn encode_query(input: &str) -> String {
    input
        .replace('%', "%25")
        .replace(' ', "%20")
        .replace('&', "%26")
        .replace('+', "%2B")
}

fn parse_duration_str(text: &str) -> u64 {
    let parts: Vec<u64> = text.split(':').filter_map(|p| p.trim().parse().ok()).collect();
    match parts.as_slice() {
        [m, s] => (m * 60 + s) * 1000,
        [h, m, s] => (h * 3600 + m * 60 + s) * 1000,
        _ => 0,
    }
}
