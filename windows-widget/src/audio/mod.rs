use std::sync::{Arc, Mutex};
use std::collections::HashMap;
use std::io::Cursor;

use anyhow::Result;
use base64::{engine::general_purpose, Engine as _};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::StreamConfig;
use hound::{WavSpec, WavWriter};
use rodio::{Decoder, OutputStream, Sink};
use tracing::warn;
use uuid::Uuid;

use crate::storage::ConfigStore;

// Wrapper to make cpal::Stream Send (it is thread-safe in practice)
struct SendStream(cpal::Stream);
unsafe impl Send for SendStream {}
unsafe impl Sync for SendStream {}

pub struct AudioManager {
    config: Arc<ConfigStore>,
    recording_streams: Arc<Mutex<HashMap<String, SendStream>>>,
    recording_buffers: Arc<Mutex<HashMap<String, Arc<Mutex<Vec<i16>>>>>>,
}

impl AudioManager {
    pub fn new(config: Arc<ConfigStore>) -> Result<Self> {
        // Test that audio output works
        let _ = OutputStream::try_default()?;
        
        Ok(Self {
            config,
            recording_streams: Arc::new(Mutex::new(HashMap::new())),
            recording_buffers: Arc::new(Mutex::new(HashMap::new())),
        })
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
    
    /// Start recording audio from microphone
    pub async fn start_recording(&self, target_peer_id: String) -> Result<()> {
        let host = cpal::default_host();
        let device = host.default_input_device()
            .ok_or_else(|| anyhow::anyhow!("No input device available"))?;
        
        let config = StreamConfig {
            channels: 1,
            sample_rate: cpal::SampleRate(48000),
            buffer_size: cpal::BufferSize::Default,
        };
        
        // Use Arc<Mutex<Vec<i16>>> for the buffer so it can be shared with the callback
        let buffer = Arc::new(Mutex::new(Vec::new()));
        let buffer_clone = buffer.clone();
        
        let stream = device.build_input_stream(
            &config,
            move |data: &[f32], _: &cpal::InputCallbackInfo| {
                if let Ok(mut buf) = buffer_clone.lock() {
                    // Convert f32 samples to i16 for WAV
                    for &sample in data {
                        let sample_i16 = (sample.clamp(-1.0, 1.0) * i16::MAX as f32) as i16;
                        buf.push(sample_i16);
                    }
                }
            },
            |err| warn!("Recording error: {}", err),
            None,
        )?;
        
        stream.play()?;
        
        self.recording_streams.lock().unwrap().insert(target_peer_id.clone(), SendStream(stream));
        // Store the Arc<Mutex<Vec<i16>>> directly
        self.recording_buffers.lock().unwrap().insert(target_peer_id, buffer);
        
        Ok(())
    }
    
    /// Stop recording and return base64-encoded WAV data
    pub async fn stop_recording(&self, target_peer_id: String) -> Result<String> {
        // Stop stream
        if let Some(stream) = self.recording_streams.lock().unwrap().remove(&target_peer_id) {
            drop(stream); // This stops the stream
        }
        
        // Get recorded data
        let buffer = self.recording_buffers.lock().unwrap().remove(&target_peer_id)
            .unwrap_or_else(|| Arc::new(Mutex::new(Vec::new())));
        
        let buffer_data = buffer.lock().unwrap().clone();
        
        if buffer_data.is_empty() {
            return Ok(String::new());
        }
        
        // Write as WAV using hound
        let spec = WavSpec {
            channels: 1,
            sample_rate: 48000,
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
