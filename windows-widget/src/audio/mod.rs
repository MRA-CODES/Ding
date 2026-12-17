use std::sync::{
    atomic::{AtomicBool, AtomicUsize, Ordering},
    Arc, Mutex,
};
use std::collections::HashMap;
use std::io::Cursor;

use anyhow::Result;
use base64::{engine::general_purpose, Engine as _};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::StreamConfig;
use hound::{WavSpec, WavWriter};
use rodio::{Decoder, OutputStream, Sink};
use tauri::{AppHandle, Emitter};
use tracing::warn;

use crate::storage::ConfigStore;

// Wrapper to make cpal::Stream Send (it is thread-safe in practice)
struct SendStream(cpal::Stream);
unsafe impl Send for SendStream {}
unsafe impl Sync for SendStream {}

pub struct AudioManager {
    config: Arc<ConfigStore>,
    recording_streams: Arc<Mutex<HashMap<String, SendStream>>>,
    recording_buffers: Arc<Mutex<HashMap<String, Arc<Mutex<Vec<i16>>>>>>,
    recording_sample_rate: Arc<Mutex<HashMap<String, u32>>>,
    urgent_cancel: Arc<AtomicBool>,
    urgent_playing: Arc<AtomicBool>,
    urgent_queued: Arc<AtomicUsize>,
}

impl AudioManager {
    pub fn new(config: Arc<ConfigStore>) -> Result<Self> {
        // Test that audio output works
        let _ = OutputStream::try_default()?;
        
        Ok(Self {
            config,
            recording_streams: Arc::new(Mutex::new(HashMap::new())),
            recording_buffers: Arc::new(Mutex::new(HashMap::new())),
            recording_sample_rate: Arc::new(Mutex::new(HashMap::new())),
            urgent_cancel: Arc::new(AtomicBool::new(false)),
            urgent_playing: Arc::new(AtomicBool::new(false)),
            urgent_queued: Arc::new(AtomicUsize::new(0)),
        })
    }

    pub fn stop_urgent(&self, app_handle: Option<&AppHandle>) {
        self.urgent_queued.store(0, Ordering::SeqCst);
        self.urgent_cancel.store(true, Ordering::SeqCst);
        self.urgent_playing.store(false, Ordering::SeqCst);
        if let Some(app) = app_handle {
            let _ = app.emit("urgent-state", false);
        }
    }

    /// Play a 10-second emergency ring, concatenating queued repeats sequentially without overlapping.
    pub async fn play_urgent_10s(&self, volume: f32, app_handle: Option<AppHandle>) -> Result<()> {
        if self
            .urgent_playing
            .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
            .is_err()
        {
            // Already ringing; enqueue one sequential follow-up instead of overlapping audio streams
            self.urgent_queued.fetch_add(1, Ordering::SeqCst);
            return Ok(());
        }

        self.urgent_cancel.store(false, Ordering::SeqCst);
        if let Some(app) = app_handle.as_ref() {
            let _ = app.emit("urgent-state", true);
        }

        let cancel = self.urgent_cancel.clone();
        let playing = self.urgent_playing.clone();
        let queued = self.urgent_queued.clone();
        let effective_vol = volume.clamp(0.0, 1.0);

        let res = tokio::task::spawn_blocking(move || -> Result<()> {
            let wav_data = Self::generate_urgent_siren_wav()?;
            let (_stream, handle) = OutputStream::try_default()?;
            let sink = Sink::try_new(&handle)?;
            sink.set_volume(effective_vol);

            loop {
                let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10);
                while std::time::Instant::now() < deadline && !cancel.load(Ordering::SeqCst) {
                    let cursor = Cursor::new(wav_data.clone());
                    if let Ok(source) = Decoder::new(cursor) {
                        sink.append(source);
                    }
                    while !sink.empty() && !cancel.load(Ordering::SeqCst) && std::time::Instant::now() < deadline {
                        std::thread::sleep(std::time::Duration::from_millis(50));
                    }
                    if cancel.load(Ordering::SeqCst) {
                        sink.stop();
                        break;
                    }
                }
                if cancel.load(Ordering::SeqCst) {
                    queued.store(0, Ordering::SeqCst);
                    break;
                }
                // Play next queued emergency burst sequentially if triggered again while active
                let prev = queued.fetch_update(Ordering::SeqCst, Ordering::SeqCst, |v| {
                    if v > 0 { Some(v - 1) } else { None }
                });
                if prev.is_err() {
                    break;
                }
            }
            playing.store(false, Ordering::SeqCst);
            Ok(())
        })
        .await;

        self.urgent_playing.store(false, Ordering::SeqCst);
        if let Some(app) = app_handle.as_ref() {
            let _ = app.emit("urgent-state", false);
        }

        res??;
        Ok(())
    }
    
    /// Play base64-encoded WAV audio data
    pub async fn play_base64(&self, audio_data: String, volume: f32) -> Result<()> {
        tokio::task::spawn_blocking(move || -> Result<()> {
            let bytes = general_purpose::STANDARD.decode(audio_data)?;
            let cursor = Cursor::new(bytes);
            let source = Decoder::new(cursor)?;

            let (_stream, handle) = OutputStream::try_default()?;
            let sink = Sink::try_new(&handle)?;
            sink.set_volume(volume);
            sink.append(source);
            sink.sleep_until_end();
            Ok(())
        })
        .await??;

        Ok(())
    }
    
    /// Play a simple generated tone as default alert (WAV format)
    pub async fn play_default(&self, volume: f32) -> Result<()> {
        tokio::task::spawn_blocking(move || -> Result<()> {
            let wav_data = Self::generate_ding_wav()?;
            let cursor = Cursor::new(wav_data);
            let source = Decoder::new(cursor)?;

            let (_stream, handle) = OutputStream::try_default()?;
            let sink = Sink::try_new(&handle)?;
            sink.set_volume(volume);
            sink.append(source);
            sink.sleep_until_end();
            Ok(())
        })
        .await??;

        Ok(())
    }
    
    /// Generate a pleasant ding sound as WAV bytes (pure Rust, no external deps)
    fn generate_ding_wav() -> Result<Vec<u8>> {
        let sample_rate = 48000;
        let duration = 0.8; // seconds
        let frequency = 880.0; // A5
        let frequency2 = 1320.0; // E6 (harmonic)
        
        let spec = WavSpec {
            channels: 1,
            sample_rate,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        
        let mut data = Vec::new();
        let cursor = Cursor::new(&mut data);
        let mut writer = WavWriter::new(cursor, spec)?;
        
        for i in 0..(sample_rate as f32 * duration) as usize {
            let t = i as f32 / sample_rate as f32;
            // Envelope: quick attack, exponential decay
            let envelope = (-t * 4.0).exp();
            // Two-tone ding with harmonic
            let sample = ((2.0 * std::f32::consts::PI * frequency * t).sin() 
                + 0.5 * (2.0 * std::f32::consts::PI * frequency2 * t).sin()) 
                * envelope * 0.3;
            
            // Convert to i16
            let sample_i16 = (sample * i16::MAX as f32) as i16;
            writer.write_sample(sample_i16)?;
        }
        
        writer.finalize()?;
        Ok(data)
    }

    fn generate_urgent_siren_wav() -> Result<Vec<u8>> {
        let sample_rate = 48000;
        let duration = 1.0_f32;
        let spec = WavSpec {
            channels: 1,
            sample_rate,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        let mut data = Vec::new();
        let cursor = Cursor::new(&mut data);
        let mut writer = WavWriter::new(cursor, spec)?;

        let total = (sample_rate as f32 * duration) as usize;
        for i in 0..total {
            let t = i as f32 / sample_rate as f32;
            let phase = (t % 0.333) / 0.333;
            let gate = if phase < 0.72 { 1.0 } else { 0.08 };
            let freq = if (i / (sample_rate as usize / 6)) % 2 == 0 {
                1174.66_f32
            } else {
                987.77_f32
            };
            let sample = ((2.0 * std::f32::consts::PI * freq * t).sin()
                + 0.4 * (2.0 * std::f32::consts::PI * freq * 1.5 * t).sin())
                * gate
                * 0.42;
            writer.write_sample((sample * i16::MAX as f32) as i16)?;
        }
        writer.finalize()?;
        Ok(data)
    }
    
    /// Start recording audio from microphone using device native config for reliable capture
    pub async fn start_recording(&self, target_peer_id: String) -> Result<()> {
        let host = cpal::default_host();
        let device = host.default_input_device()
            .ok_or_else(|| anyhow::anyhow!("No input device available"))?;

        let default_cfg = device.default_input_config()?;
        let channels = default_cfg.channels().max(1);
        let sample_rate = default_cfg.sample_rate().0;
        let config = StreamConfig {
            channels,
            sample_rate: default_cfg.sample_rate(),
            buffer_size: cpal::BufferSize::Default,
        };

        let buffer = Arc::new(Mutex::new(Vec::new()));
        let buffer_clone = buffer.clone();
        let ch_count = channels as usize;

        let stream = device.build_input_stream(
            &config,
            move |data: &[f32], _: &cpal::InputCallbackInfo| {
                if let Ok(mut buf) = buffer_clone.lock() {
                    for frame in data.chunks(ch_count) {
                        let sum: f32 = frame.iter().copied().sum();
                        let mono = (sum / ch_count as f32).clamp(-1.0, 1.0);
                        buf.push((mono * i16::MAX as f32) as i16);
                    }
                }
            },
            |err| warn!("Recording error: {}", err),
            None,
        )?;

        stream.play()?;

        self.recording_streams.lock().unwrap().insert(target_peer_id.clone(), SendStream(stream));
        self.recording_buffers.lock().unwrap().insert(target_peer_id.clone(), buffer);
        self.recording_sample_rate.lock().unwrap().insert(target_peer_id, sample_rate);

        Ok(())
    }

    /// Stop recording and return base64-encoded WAV data
    pub async fn stop_recording(&self, target_peer_id: String) -> Result<String> {
        if let Some(stream) = self.recording_streams.lock().unwrap().remove(&target_peer_id) {
            drop(stream);
        }

        let buffer = self.recording_buffers.lock().unwrap().remove(&target_peer_id)
            .unwrap_or_else(|| Arc::new(Mutex::new(Vec::new())));
        let sample_rate = self.recording_sample_rate.lock().unwrap().remove(&target_peer_id)
            .unwrap_or(48000);

        let buffer_data = buffer.lock().unwrap().clone();

        if buffer_data.is_empty() {
            return Ok(String::new());
        }

        let spec = WavSpec {
            channels: 1,
            sample_rate,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        
        let mut data = Vec::new();
        let cursor = Cursor::new(&mut data);
        let mut writer = WavWriter::new(cursor, spec)?;
        for sample in buffer_data {
            writer.write_sample(sample)?;
        }
        writer.finalize()?;
        
        // Base64 encode
        let base64 = general_purpose::STANDARD.encode(&data);
        Ok(base64)
    }
}
