use std::io::{self, Read, Seek, SeekFrom};

use reqwest::blocking::Client;
use reqwest::header::RANGE;
use symphonia::core::io::MediaSource;

const CHUNK_SIZE: usize = 256 * 1024; // 256 KiB HTTP range chunk

/// Seekable HTTP Range MediaSource for Symphonia.
/// Streams audio in 256 KiB chunks so playback starts rapidly and supports instant scrubbing.
pub struct HttpRangeMediaSource {
    client: Client,
    url: String,
    total_len: Option<u64>,
    pos: u64,
    buf: Vec<u8>,
    buf_start: u64,
}

impl HttpRangeMediaSource {
    pub fn open(url: String) -> io::Result<Self> {
        let client = Client::builder()
            .user_agent("RetroPod/1.0 (Android)")
            .build()
            .map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;

        let head = client
            .head(&url)
            .send()
            .map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;

        let total_len = head
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.parse::<u64>().ok());

        Ok(Self {
            client,
            url,
            total_len,
            pos: 0,
            buf: Vec::new(),
            buf_start: 0,
        })
    }

    fn fetch_chunk(&mut self, offset: u64) -> io::Result<()> {
        let end = match self.total_len {
            Some(total) if offset >= total => {
                self.buf.clear();
                self.buf_start = offset;
                return Ok(());
            }
            Some(total) => (offset + CHUNK_SIZE as u64 - 1).min(total - 1),
            None => offset + CHUNK_SIZE as u64 - 1,
        };

        let range_header = format!("bytes={offset}-{end}");
        let resp = self
            .client
            .get(&self.url)
            .header(RANGE, range_header)
            .send()
            .map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;

        let data = resp
            .bytes()
            .map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;

        self.buf = data.to_vec();
        self.buf_start = offset;
        Ok(())
    }
}

impl Read for HttpRangeMediaSource {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        if let Some(total) = self.total_len {
            if self.pos >= total {
                return Ok(0);
            }
        }

        let buf_end = self.buf_start + self.buf.len() as u64;
        if self.pos < self.buf_start || self.pos >= buf_end {
            self.fetch_chunk(self.pos)?;
        }

        if self.buf.is_empty() {
            return Ok(0);
        }

        let local_offset = (self.pos - self.buf_start) as usize;
        let available = self.buf.len().saturating_sub(local_offset);
        let to_copy = available.min(out.len());
        out[..to_copy].copy_from_slice(&self.buf[local_offset..local_offset + to_copy]);
        self.pos += to_copy as u64;
        Ok(to_copy)
    }
}

impl Seek for HttpRangeMediaSource {
    fn seek(&mut self, style: SeekFrom) -> io::Result<u64> {
        let new_pos = match style {
            SeekFrom::Start(n) => n as i64,
            SeekFrom::Current(delta) => self.pos as i64 + delta,
            SeekFrom::End(delta) => {
                let total = self.total_len.ok_or_else(|| {
                    io::Error::new(io::ErrorKind::Unsupported, "Unknown content length")
                })?;
                total as i64 + delta
            }
        };
        if new_pos < 0 {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "Negative seek"));
        }
        self.pos = new_pos as u64;
        Ok(self.pos)
    }
}

impl MediaSource for HttpRangeMediaSource {
    fn is_seekable(&self) -> bool {
        self.total_len.is_some()
    }

    fn byte_len(&self) -> Option<u64> {
        self.total_len
    }
}
