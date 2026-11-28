use std::fs::File;
use std::path::Path;
use std::sync::{
    atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering},
    Arc, Mutex,
};
use std::time::Duration;

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::HeapRb;
use rubato::{FftFixedIn, Resampler};
use symphonia::core::{
    audio::SampleBuffer,
    codecs::DecoderOptions,
    errors::Error as SymphoniaError,
    formats::{FormatOptions, FormatReader, SeekMode, SeekTo},
    io::{MediaSource, MediaSourceStream},
    meta::MetadataOptions,
    probe::Hint,
    units::{Time, TimeBase},
};
use tokio::sync::mpsc;

use crate::audio::http_source::HttpRangeMediaSource;
use crate::models::{AudioStream, PlaybackState, PlayerStatus, RepeatMode, Track};

const RING_CAPACITY: usize = 48_000 * 2 * 4; // ~4 seconds of stereo f32 PCM at 48kHz
const RESAMPLE_CHUNK: usize = 1024;

#[uniffi::export(callback_interface)]
pub trait PlaybackObserver: Send + Sync {
    fn on_state_changed(&self, state: PlaybackState);
}

enum AudioCommand {
    Load { track: Track, stream: AudioStream },
    PreloadNext { track: Track, stream: AudioStream, index: usize },
    Play,
    Pause,
    Seek(u64),
    SetVolume(f32),
    SetQueue { tracks: Vec<Track>, start_index: usize },
    ToggleShuffle,
    CycleRepeat,
}

struct ActivePipeline {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn symphonia::core::codecs::Decoder>,
    track_id: u32,
    source_sample_rate: u32,
    time_base: Option<TimeBase>,
    channels: usize,
    resampler: Option<FftFixedIn<f32>>,
    resample_in: Vec<Vec<f32>>,
    _cpal_stream: cpal::Stream,
    producer: ringbuf::HeapProd<f32>,
    /// Set once the demuxer hit end-of-stream; the pipeline is retired only after the ring drains.
    eof: bool,
}

impl ActivePipeline {
    /// Pushes interleaved f32 PCM frames into the lock-free ring buffer,
    /// transparently resampling high-res FLAC (e.g., 44.1/96/192 kHz) to hardware output rate.
    fn push_interleaved(&mut self, interleaved: &[f32]) {
        let Some(ref mut resampler) = self.resampler else {
            for &s in interleaved {
                let _ = self.producer.try_push(s);
            }
            return;
        };

        let ch = self.channels.max(1);
        for frame in interleaved.chunks_exact(ch) {
            for c in 0..ch {
                self.resample_in[c].push(frame[c]);
            }
            if self.resample_in[0].len() >= RESAMPLE_CHUNK {
                if let Ok(out_channels) = resampler.process(&self.resample_in, None) {
                    let out_frames = out_channels.first().map(|v| v.len()).unwrap_or(0);
                    for i in 0..out_frames {
                        for c in 0..ch {
                            let _ = self.producer.try_push(out_channels[c][i]);
                        }
                    }
                }
                for buf in &mut self.resample_in {
                    buf.clear();
                }
            }
        }
    }

    fn packet_ts_ms(&self, ts: u64) -> u64 {
        if let Some(tb) = self.time_base {
            let t = tb.calc_time(ts);
            t.seconds * 1000 + (t.frac * 1000.0) as u64
        } else {
            (ts * 1000) / self.source_sample_rate.max(1) as u64
        }
    }
}

pub struct AudioEngine {
    cmd_tx: mpsc::UnboundedSender<AudioCommand>,
    state: Arc<Mutex<PlaybackState>>,
    position_ms: Arc<AtomicU64>,
    is_playing: Arc<AtomicBool>,
    volume_bits: Arc<AtomicU32>,
}

impl AudioEngine {
    pub fn new(observer: Box<dyn PlaybackObserver>) -> Self {
        let (cmd_tx, mut cmd_rx) = mpsc::unbounded_channel::<AudioCommand>();
        let state = Arc::new(Mutex::new(PlaybackState {
            current_track: None,
            queue: Vec::new(),
            queue_index: 0,
            status: PlayerStatus::Idle,
            position_ms: 0,
            duration_ms: 0,
            volume: 0.85,
            shuffle_enabled: false,
            repeat_mode: RepeatMode::Off,
            is_offline_source: false,
        }));
        let position_ms = Arc::new(AtomicU64::new(0));
        let is_playing = Arc::new(AtomicBool::new(false));
        let volume_bits = Arc::new(AtomicU32::new(0.85f32.to_bits()));
        let observer = Arc::new(observer);

        // 60Hz (~16ms) playback position broadcaster for smooth scrubber & ELRC word sync
        {
            let state_c = Arc::clone(&state);
            let pos_c = Arc::clone(&position_ms);
            let play_c = Arc::clone(&is_playing);
            let obs_c = Arc::clone(&observer);

            std::thread::spawn(move || loop {
                std::thread::sleep(Duration::from_millis(16));
                if play_c.load(Ordering::Relaxed) {
                    let mut g = state_c.lock().unwrap();
                    g.position_ms = pos_c.load(Ordering::Relaxed);
                    obs_c.on_state_changed(g.clone());
                }
            });
        }

        // Dedicated real-time decode, resample, and cpal/AAudio output thread
        {
            let state_c = Arc::clone(&state);
            let pos_c = Arc::clone(&position_ms);
            let play_c = Arc::clone(&is_playing);
            let vol_c = Arc::clone(&volume_bits);
            let obs_c = Arc::clone(&observer);

            std::thread::spawn(move || {
                let mut active: Option<ActivePipeline> = None;
                let mut preloaded: Option<(Track, AudioStream, usize)> = None;
                let mut sample_buf: Option<SampleBuffer<f32>> = None;

                loop {
                    while let Ok(cmd) = cmd_rx.try_recv() {
                        match cmd {
                            AudioCommand::Load { track, stream } => {
                                {
                                    let mut g = state_c.lock().unwrap();
                                    g.current_track = Some(track.clone());
                                    g.duration_ms = track.duration_ms;
                                    g.position_ms = 0;
                                    g.status = PlayerStatus::Buffering;
                                    g.is_offline_source = stream.is_local_file;
                                    obs_c.on_state_changed(g.clone());
                                }
                                pos_c.store(0, Ordering::Relaxed);
                                sample_buf = None;

                                match open_pipeline(&stream, Arc::clone(&play_c), Arc::clone(&vol_c)) {
                                    Ok(pipeline) => {
                                        active = Some(pipeline);
                                        play_c.store(true, Ordering::Relaxed);
                                        let mut g = state_c.lock().unwrap();
                                        g.status = PlayerStatus::Playing;
                                        obs_c.on_state_changed(g.clone());
                                    }
                                    Err(_) => {
                                        active = None;
                                        play_c.store(false, Ordering::Relaxed);
                                        let mut g = state_c.lock().unwrap();
                                        g.status = PlayerStatus::Idle;
                                        obs_c.on_state_changed(g.clone());
                                    }
                                }
                            }
                            AudioCommand::PreloadNext { track, stream, index } => {
                                preloaded = Some((track, stream, index));
                            }
                            AudioCommand::Play => {
                                play_c.store(true, Ordering::Relaxed);
                                let mut g = state_c.lock().unwrap();
                                g.status = PlayerStatus::Playing;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::Pause => {
                                play_c.store(false, Ordering::Relaxed);
                                let mut g = state_c.lock().unwrap();
                                g.status = PlayerStatus::Paused;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::Seek(target_ms) => {
                                if let Some(ref mut pipe) = active {
                                    let secs = target_ms / 1000;
                                    let frac = (target_ms % 1000) as f64 / 1000.0;
                                    let _ = pipe.format.seek(
                                        SeekMode::Accurate,
                                        SeekTo::Time {
                                            time: Time::new(secs, frac),
                                            track_id: Some(pipe.track_id),
                                        },
                                    );
                                    pipe.decoder.reset();
                                    for b in &mut pipe.resample_in {
                                        b.clear();
                                    }
                                }
                                pos_c.store(target_ms, Ordering::Relaxed);
                                let mut g = state_c.lock().unwrap();
                                g.position_ms = target_ms;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::SetVolume(vol) => {
                                let clamped = vol.clamp(0.0, 1.0);
                                vol_c.store(clamped.to_bits(), Ordering::Relaxed);
                                let mut g = state_c.lock().unwrap();
                                g.volume = clamped;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::SetQueue { tracks, start_index } => {
                                let mut g = state_c.lock().unwrap();
                                g.queue = tracks;
                                g.queue_index = start_index as u32;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::ToggleShuffle => {
                                let mut g = state_c.lock().unwrap();
                                g.shuffle_enabled = !g.shuffle_enabled;
                                obs_c.on_state_changed(g.clone());
                            }
                            AudioCommand::CycleRepeat => {
                                let mut g = state_c.lock().unwrap();
                                g.repeat_mode = match g.repeat_mode {
                                    RepeatMode::Off => RepeatMode::All,
                                    RepeatMode::All => RepeatMode::One,
                                    RepeatMode::One => RepeatMode::Off,
                                };
                                obs_c.on_state_changed(g.clone());
                            }
                        }
                    }

                    if play_c.load(Ordering::Relaxed) {
                        // A pipeline that reached end-of-stream is retired only after its ring
                        // buffer has fully drained, so the tail of every track is audible.
                        let drained = matches!(&active, Some(p) if p.eof && p.producer.is_empty());
                        if drained {
                            active = None;
                            if let Some((next_track, next_stream, next_index)) = preloaded.take() {
                                match open_pipeline(&next_stream, Arc::clone(&play_c), Arc::clone(&vol_c)) {
                                    Ok(p) => {
                                        active = Some(p);
                                        sample_buf = None;
                                        pos_c.store(0, Ordering::Relaxed);
                                        let mut g = state_c.lock().unwrap();
                                        g.current_track = Some(next_track.clone());
                                        g.duration_ms = next_track.duration_ms;
                                        g.queue_index = next_index as u32;
                                        g.position_ms = 0;
                                        g.status = PlayerStatus::Playing;
                                        g.is_offline_source = next_stream.is_local_file;
                                        obs_c.on_state_changed(g.clone());
                                    }
                                    Err(_) => {
                                        play_c.store(false, Ordering::Relaxed);
                                        let mut g = state_c.lock().unwrap();
                                        g.status = PlayerStatus::Ended;
                                        obs_c.on_state_changed(g.clone());
                                    }
                                }
                            } else {
                                play_c.store(false, Ordering::Relaxed);
                                let mut g = state_c.lock().unwrap();
                                g.status = PlayerStatus::Ended;
                                obs_c.on_state_changed(g.clone());
                            }
                            continue;
                        }

                        if let Some(ref mut pipe) = active {
                            if !pipe.eof && pipe.producer.vacant_len() > 8192 {
                                match pipe.format.next_packet() {
                                    Ok(packet) => {
                                        if packet.track_id() != pipe.track_id {
                                            continue;
                                        }
                                        // Compute the timestamp before `decode` mutably borrows the decoder.
                                        let ts_ms = pipe.packet_ts_ms(packet.ts());
                                        if let Ok(decoded) = pipe.decoder.decode(&packet) {
                                            pos_c.store(ts_ms, Ordering::Relaxed);

                                            // Variable block-size FLAC can grow past the first packet's
                                            // capacity; reallocate instead of panicking on the audio thread.
                                            let needed = decoded.capacity() * decoded.spec().channels.count();
                                            if sample_buf.as_ref().map_or(true, |b| b.capacity() < needed) {
                                                sample_buf = Some(SampleBuffer::<f32>::new(
                                                    decoded.capacity() as u64,
                                                    *decoded.spec(),
                                                ));
                                            }
                                            if let Some(buf) = sample_buf.as_mut() {
                                                buf.copy_interleaved_ref(decoded);
                                                pipe.push_interleaved(buf.samples());
                                            }
                                        }
                                    }
                                    Err(SymphoniaError::IoError(ref e))
                                        if e.kind() == std::io::ErrorKind::UnexpectedEof =>
                                    {
                                        pipe.eof = true;
                                    }
                                    Err(SymphoniaError::ResetRequired) => {
                                        pipe.eof = true;
                                    }
                                    Err(_) => {}
                                }
                                continue;
                            }
                        }
                    }

                    std::thread::sleep(Duration::from_millis(5));
                }
            });
        }

        Self {
            cmd_tx,
            state,
            position_ms,
            is_playing,
            volume_bits,
        }
    }

    pub fn load(&self, track: Track, stream: AudioStream) {
        let _ = self.cmd_tx.send(AudioCommand::Load { track, stream });
    }
    pub fn preload_next(&self, track: Track, stream: AudioStream, index: usize) {
        let _ = self.cmd_tx.send(AudioCommand::PreloadNext { track, stream, index });
    }
    pub fn play(&self) { let _ = self.cmd_tx.send(AudioCommand::Play); }
    pub fn pause(&self) { let _ = self.cmd_tx.send(AudioCommand::Pause); }
    pub fn seek(&self, ms: u64) { let _ = self.cmd_tx.send(AudioCommand::Seek(ms)); }
    pub fn set_volume(&self, vol: f32) { let _ = self.cmd_tx.send(AudioCommand::SetVolume(vol)); }
    pub fn set_queue(&self, tracks: Vec<Track>, start_index: usize) {
        let _ = self.cmd_tx.send(AudioCommand::SetQueue { tracks, start_index });
    }
    pub fn toggle_shuffle(&self) { let _ = self.cmd_tx.send(AudioCommand::ToggleShuffle); }
    pub fn cycle_repeat(&self) { let _ = self.cmd_tx.send(AudioCommand::CycleRepeat); }
    pub fn current_state(&self) -> PlaybackState { self.state.lock().unwrap().clone() }
    pub fn current_volume(&self) -> f32 { f32::from_bits(self.volume_bits.load(Ordering::Relaxed)) }
    pub fn current_position_ms(&self) -> u64 { self.position_ms.load(Ordering::Relaxed) }
    pub fn is_playing(&self) -> bool { self.is_playing.load(Ordering::Relaxed) }
}

fn open_pipeline(
    stream: &AudioStream,
    is_playing: Arc<AtomicBool>,
    volume_bits: Arc<AtomicU32>,
) -> Result<ActivePipeline, String> {
    let source: Box<dyn MediaSource> = if stream.is_local_file {
        Box::new(File::open(&stream.url).map_err(|e| e.to_string())?)
    } else {
        Box::new(HttpRangeMediaSource::open(stream.url.clone()).map_err(|e| e.to_string())?)
    };

    let mss = MediaSourceStream::new(source, Default::default());
    let mut hint = Hint::new();
    if let Some(ext) = Path::new(&stream.url).extension().and_then(|e| e.to_str()) {
        hint.with_extension(&ext.to_ascii_lowercase());
    } else if stream.mime_type.contains("flac") {
        hint.with_extension("flac");
    } else if stream.mime_type.contains("mp4") {
        hint.with_extension("m4a");
    } else if stream.mime_type.contains("webm") {
        hint.with_extension("webm");
    }

    let probed = symphonia::default::get_probe()
        .format(&hint, mss, &FormatOptions::default(), &MetadataOptions::default())
        .map_err(|e| e.to_string())?;

    let format = probed.format;
    let track = format
        .default_track()
        .ok_or_else(|| "No default audio track".to_string())?;
    let track_id = track.id;
    let source_sample_rate = track.codec_params.sample_rate.unwrap_or(44_100);
    let time_base = track.codec_params.time_base;
    let channels = track.codec_params.channels.map(|c| c.count()).unwrap_or(2);

    let decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|e| e.to_string())?;

    let host = cpal::default_host();
    let device = host
        .default_output_device()
        .ok_or_else(|| "No audio output device".to_string())?;

    // Match Android hardware output sample rate (typically 48kHz) and resample high-res FLAC cleanly
    let hw_rate = device
        .default_output_config()
        .map(|c| c.sample_rate().0)
        .unwrap_or(48_000);

    let resampler = if source_sample_rate != hw_rate {
        FftFixedIn::<f32>::new(
            source_sample_rate as usize,
            hw_rate as usize,
            RESAMPLE_CHUNK,
            2,
            channels,
        )
        .ok()
    } else {
        None
    };

    let rb = HeapRb::<f32>::new(RING_CAPACITY);
    let (producer, mut consumer) = rb.split();

    let config = cpal::StreamConfig {
        channels: channels as u16,
        sample_rate: cpal::SampleRate(hw_rate),
        buffer_size: cpal::BufferSize::Default,
    };

    let cpal_stream = device
        .build_output_stream(
            &config,
            move |out: &mut [f32], _| {
                let playing = is_playing.load(Ordering::Relaxed);
                let gain = f32::from_bits(volume_bits.load(Ordering::Relaxed));
                for sample in out.iter_mut() {
                    *sample = if playing {
                        consumer.try_pop().unwrap_or(0.0) * gain
                    } else {
                        0.0
                    };
                }
            },
            |_err| {},
            None,
        )
        .map_err(|e| e.to_string())?;
    cpal_stream.play().map_err(|e| e.to_string())?;

    Ok(ActivePipeline {
        format,
        decoder,
        track_id,
        source_sample_rate,
        time_base,
        channels,
        resampler,
        resample_in: vec![Vec::with_capacity(RESAMPLE_CHUNK); channels],
        _cpal_stream: cpal_stream,
        producer,
        eof: false,
    })
}
