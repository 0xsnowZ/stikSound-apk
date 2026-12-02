use std::io::Cursor;
use std::num::NonZeroU64;

use gif::{ColorOutput, DecodeOptions, DisposalMethod, MemoryLimit};
use image::imageops::FilterType;
use image::{ImageFormat as ImgFmt, ImageReader, Rgba, RgbaImage};
use sha2::{Digest, Sha256};

use stiksound_audio_engine::{
    compute_waveform_peaks, encode_wav_pcm16, probe_audio, render_synced_pcm_48k,
    render_trimmed_pcm_48k, sniff_audio_format, AudioContainerFormat, DEFAULT_VIDEO_MAX_MS,
    MAX_AUDIO_BYTES, MIN_TRIM_DURATION_MS,
};
use stiksound_image_engine::{
    composite_on_matte, compute_square_crop_zoomed, encode_animated_webp_under_500kb,
    encode_webp_under_100kb, parse_hex_rgb, probe_image, validate_whatsapp_webp,
    RgbaFrame512Timed, StickerImageFormat, MAX_GIF_CANVAS_BYTES, MAX_GIF_DECODED_BYTES,
    MAX_GIF_FRAMES, MAX_GIF_FRAME_PIXELS, MAX_IMAGE_BYTES, STICKER_SIZE_PX,
};
use stiksound_project_store::{
    read_zip_package, validate_zip_entry_path, write_zip_bytes, MAX_PACKAGE_FILES,
};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiStikError {
    #[error("{code}: {detail}")]
    Failure { code: String, detail: String },
}

fn map_prefixed_error(raw: impl std::fmt::Display, fallback_code: &str) -> FfiStikError {
    let text = raw.to_string();
    if let Some((code, msg)) = text.split_once(':') {
        let trimmed_code = code.trim();
        if !trimmed_code.is_empty()
            && trimmed_code
                .chars()
                .all(|c| c.is_ascii_lowercase() || c == '-')
        {
            return FfiStikError::Failure {
                code: trimmed_code.to_string(),
                detail: msg.trim().to_string(),
            };
        }
    }
    FfiStikError::Failure {
        code: fallback_code.to_string(),
        detail: text,
    }
}

fn fail(code: &str, message: impl Into<String>) -> FfiStikError {
    FfiStikError::Failure {
        code: code.to_string(),
        detail: message.into(),
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiImageProbe {
    pub format: String,
    pub width: u32,
    pub height: u32,
    pub has_alpha: bool,
    pub animated: bool,
    pub frame_count: u32,
    pub duration_ms: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRgbaFrame {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiTimedRgbaFrame {
    pub rgba: Vec<u8>,
    pub duration_ms: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiAudioProbeWithPeaks {
    pub format: String,
    pub duration_ms: u32,
    pub sample_rate: u32,
    pub channels: u16,
    pub mins: Vec<f32>,
    pub maxs: Vec<f32>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiZipEntry {
    pub path: String,
    pub bytes: Vec<u8>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiValidatedWebp {
    pub width: u32,
    pub height: u32,
    pub animated: bool,
    pub has_alpha: bool,
    pub frame_count: u32,
    pub total_duration_ms: u32,
    pub byte_len: u32,
}

fn image_format_str(fmt: StickerImageFormat) -> &'static str {
    match fmt {
        StickerImageFormat::Png => "png",
        StickerImageFormat::Jpeg => "jpeg",
        StickerImageFormat::Webp => "webp",
        StickerImageFormat::Gif => "gif",
    }
}

fn audio_format_str(fmt: AudioContainerFormat) -> &'static str {
    match fmt {
        AudioContainerFormat::Mp3 => "mp3",
        AudioContainerFormat::Wav => "wav",
        AudioContainerFormat::Ogg => "ogg",
        AudioContainerFormat::M4a => "m4a",
        AudioContainerFormat::Aac => "aac",
    }
}

/// Checks ADTS AAC before MP3 sync bits (0xFF 0xF0..0xFF matches 0xE0 too).
fn sniff_audio_fixed(bytes: &[u8]) -> Result<AudioContainerFormat, FfiStikError> {
    if bytes.len() < 12 {
        return Err(fail("unsupported-audio", "Audio header too short"));
    }
    if bytes.len() > MAX_AUDIO_BYTES {
        return Err(fail("file-too-large", "Audio exceeds 25 MB limit"));
    }
    if bytes[0] == 0xFF && (bytes[1] & 0xF6) == 0xF0 {
        return Ok(AudioContainerFormat::Aac);
    }
    sniff_audio_format(bytes).map_err(|e| map_prefixed_error(e, "unsupported-audio"))
}

fn crop_rgba_with_zoom(
    src: &RgbaImage,
    crop_x: f32,
    crop_y: f32,
    crop_zoom: f32,
    force_exact_512: bool,
) -> RgbaImage {
    let (w, h) = src.dimensions();
    let (src_x, src_y, crop_side, output_size) =
        compute_square_crop_zoomed(w, h, crop_x, crop_y, crop_zoom, force_exact_512);
    let cropped = image::imageops::crop_imm(src, src_x, src_y, crop_side, crop_side).to_image();
    if crop_side == output_size {
        cropped
    } else {
        image::imageops::resize(&cropped, output_size, output_size, FilterType::Lanczos3)
    }
}

struct DecodedGifCanvasFrame {
    image: RgbaImage,
    delay_ms: u32,
}

fn decode_gif_full_frames(
    bytes: &[u8],
    max_frames: usize,
) -> Result<Vec<DecodedGifCanvasFrame>, FfiStikError> {
    if bytes.len() > MAX_IMAGE_BYTES {
        return Err(fail("file-too-large", "GIF exceeds 20 MB limit"));
    }
    // Validate dimensions and safety limits up front via image-engine probe.
    let probe = probe_image(bytes).map_err(|e| map_prefixed_error(e, "unsupported-image"))?;
    if probe.format != StickerImageFormat::Gif {
        return Err(fail("unsupported-image", "Expected GIF input"));
    }

    let mut opts = DecodeOptions::new();
    opts.set_color_output(ColorOutput::RGBA);
    opts.set_memory_limit(MemoryLimit::Bytes(
        NonZeroU64::new(MAX_GIF_CANVAS_BYTES).expect("GIF canvas limit is non-zero"),
    ));
    let mut decoder = opts
        .read_info(Cursor::new(bytes))
        .map_err(|e| fail("unsupported-image", format!("Invalid GIF: {e}")))?;

    let canvas_w = u32::from(decoder.width());
    let canvas_h = u32::from(decoder.height());
    let frame_pixels = u64::from(canvas_w) * u64::from(canvas_h);
    if canvas_w == 0 || canvas_h == 0 || frame_pixels > MAX_GIF_FRAME_PIXELS {
        return Err(fail("file-too-large", "GIF canvas exceeds limits"));
    }

    let mut current = RgbaImage::from_pixel(canvas_w, canvas_h, Rgba([0, 0, 0, 0]));
    let mut out = Vec::new();
    let mut total_decoded_bytes: u64 = 0;

    while let Some(frame) = decoder
        .read_next_frame()
        .map_err(|e| fail("unsupported-image", format!("Corrupt GIF frame: {e}")))?
    {
        if out.len() >= max_frames || out.len() >= MAX_GIF_FRAMES {
            break;
        }
        let prev_snapshot = if frame.dispose == DisposalMethod::Previous {
            Some(current.clone())
        } else {
            None
        };

        let fw = u32::from(frame.width);
        let fh = u32::from(frame.height);
        let fl = u32::from(frame.left);
        let ft = u32::from(frame.top);
        for y in 0..fh {
            for x in 0..fw {
                let dst_x = fl + x;
                let dst_y = ft + y;
                if dst_x >= canvas_w || dst_y >= canvas_h {
                    continue;
                }
                let idx = ((y * fw + x) * 4) as usize;
                if idx + 3 >= frame.buffer.len() {
                    continue;
                }
                let a = frame.buffer[idx + 3];
                if a > 0 {
                    current.put_pixel(
                        dst_x,
                        dst_y,
                        Rgba([
                            frame.buffer[idx],
                            frame.buffer[idx + 1],
                            frame.buffer[idx + 2],
                            a,
                        ]),
                    );
                }
            }
        }

        let raw_delay_ms = u32::from(frame.delay).saturating_mul(10);
        let normalized_delay_ms = if raw_delay_ms < 20 { 100 } else { raw_delay_ms };

        total_decoded_bytes = total_decoded_bytes.saturating_add(frame_pixels * 4);
        if total_decoded_bytes > MAX_GIF_DECODED_BYTES {
            return Err(fail("file-too-large", "GIF exceeds 256 MiB decoded budget"));
        }

        out.push(DecodedGifCanvasFrame {
            image: current.clone(),
            delay_ms: normalized_delay_ms,
        });

        match frame.dispose {
            DisposalMethod::Background => {
                for y in 0..fh {
                    for x in 0..fw {
                        let dst_x = fl + x;
                        let dst_y = ft + y;
                        if dst_x < canvas_w && dst_y < canvas_h {
                            current.put_pixel(dst_x, dst_y, Rgba([0, 0, 0, 0]));
                        }
                    }
                }
            }
            DisposalMethod::Previous => {
                if let Some(prev) = prev_snapshot {
                    current = prev;
                }
            }
            DisposalMethod::Keep | DisposalMethod::Any => {}
        }
    }

    if out.is_empty() {
        return Err(fail("unsupported-image", "GIF contains zero frames"));
    }
    Ok(out)
}

#[uniffi::export]
pub fn sniff_and_probe_image(bytes: Vec<u8>) -> Result<FfiImageProbe, FfiStikError> {
    let info = probe_image(&bytes).map_err(|e| map_prefixed_error(e, "unsupported-image"))?;
    let frame_count = if info.animated && info.frame_count < 2 {
        2
    } else {
        info.frame_count as u32
    };
    Ok(FfiImageProbe {
        format: image_format_str(info.format).to_string(),
        width: info.width,
        height: info.height,
        has_alpha: info.has_alpha,
        animated: info.animated,
        frame_count,
        duration_ms: info.duration_ms,
    })
}

#[uniffi::export]
pub fn render_cropped_sticker_rgba(
    bytes: Vec<u8>,
    crop_x: f32,
    crop_y: f32,
    crop_zoom: f32,
    force_exact_512: bool,
    matte_hex: Option<String>,
) -> Result<FfiRgbaFrame, FfiStikError> {
    let info = probe_image(&bytes).map_err(|e| map_prefixed_error(e, "unsupported-image"))?;
    let decoded_rgba: RgbaImage = if info.format == StickerImageFormat::Gif {
        let mut frames = decode_gif_full_frames(&bytes, 1)?;
        frames.remove(0).image
    } else {
        let fmt = match info.format {
            StickerImageFormat::Png => ImgFmt::Png,
            StickerImageFormat::Jpeg => ImgFmt::Jpeg,
            StickerImageFormat::Webp => ImgFmt::WebP,
            StickerImageFormat::Gif => unreachable!(),
        };
        ImageReader::with_format(Cursor::new(&bytes), fmt)
            .decode()
            .map_err(|e| fail("unsupported-image", format!("Decode failed: {e}")))?
            .to_rgba8()
    };

    let mut cropped = crop_rgba_with_zoom(&decoded_rgba, crop_x, crop_y, crop_zoom, force_exact_512);
    if let Some(hex) = matte_hex {
        cropped = composite_on_matte(&cropped, parse_hex_rgb(&hex));
    }

    Ok(FfiRgbaFrame {
        width: cropped.width(),
        height: cropped.height(),
        rgba: cropped.into_raw(),
    })
}

#[uniffi::export]
pub fn encode_static_webp_under_100kb(frame: FfiRgbaFrame) -> Result<Vec<u8>, FfiStikError> {
    let rgba = RgbaImage::from_raw(frame.width, frame.height, frame.rgba)
        .ok_or_else(|| fail("unsupported-image", "Invalid RGBA dimensions"))?;
    let normalized = if rgba.width() == STICKER_SIZE_PX && rgba.height() == STICKER_SIZE_PX {
        rgba
    } else {
        image::imageops::resize(&rgba, STICKER_SIZE_PX, STICKER_SIZE_PX, FilterType::Lanczos3)
    };
    encode_webp_under_100kb(&normalized).map_err(|e| map_prefixed_error(e, "sticker-too-large"))
}

#[uniffi::export]
pub fn decode_gif_cropped_frames(
    gif_bytes: Vec<u8>,
    crop_x: f32,
    crop_y: f32,
    crop_zoom: f32,
    force_exact_512: bool,
    target_duration_ms: u32,
) -> Result<Vec<FfiTimedRgbaFrame>, FfiStikError> {
    let raw_frames = decode_gif_full_frames(&gif_bytes, MAX_GIF_FRAMES)?;
    let cropped_frames: Vec<(Vec<u8>, u32)> = raw_frames
        .into_iter()
        .map(|f| {
            let cropped = crop_rgba_with_zoom(&f.image, crop_x, crop_y, crop_zoom, force_exact_512);
            (cropped.into_raw(), f.delay_ms.max(8))
        })
        .collect();

    let clamped_target = target_duration_ms.clamp(MIN_TRIM_DURATION_MS, DEFAULT_VIDEO_MAX_MS);
    let mut out = Vec::new();
    let mut elapsed_ms: u32 = 0;
    let mut idx = 0usize;

    while elapsed_ms < clamped_target && out.len() < MAX_GIF_FRAMES {
        let (ref rgba, delay_ms) = cropped_frames[idx % cropped_frames.len()];
        let remaining = clamped_target.saturating_sub(elapsed_ms);
        let dur = delay_ms.min(remaining).max(8);
        out.push(FfiTimedRgbaFrame {
            rgba: rgba.clone(),
            duration_ms: dur,
        });
        elapsed_ms = elapsed_ms.saturating_add(dur);
        idx += 1;
    }

    Ok(out)
}

#[uniffi::export]
pub fn encode_animated_webp_from_frames(
    frames: Vec<FfiTimedRgbaFrame>,
) -> Result<Vec<u8>, FfiStikError> {
    let converted: Vec<RgbaFrame512Timed> = frames
        .into_iter()
        .map(|f| RgbaFrame512Timed {
            rgba: f.rgba,
            duration_ms: f.duration_ms.max(8),
        })
        .collect();
    let webp = encode_animated_webp_under_500kb(&converted)
        .map_err(|e| map_prefixed_error(e, "sticker-too-large"))?;
    let _ = validate_whatsapp_webp(&webp, true).map_err(|e| map_prefixed_error(e, "encode-failed"))?;
    Ok(webp)
}

#[uniffi::export]
pub fn encode_animated_webp_from_gif(
    gif_bytes: Vec<u8>,
    crop_x: f32,
    crop_y: f32,
    crop_zoom: f32,
    start_ms: u32,
    end_ms: u32,
) -> Result<Vec<u8>, FfiStikError> {
    let span_ms = end_ms
        .saturating_sub(start_ms)
        .clamp(MIN_TRIM_DURATION_MS, DEFAULT_VIDEO_MAX_MS);
    let mut frames =
        decode_gif_cropped_frames(gif_bytes, crop_x, crop_y, crop_zoom, true, span_ms)?;
    if frames.len() == 1 {
        let half = (frames[0].duration_ms / 2).max(8);
        let copy = frames[0].rgba.clone();
        frames[0].duration_ms = half;
        frames.push(FfiTimedRgbaFrame {
            rgba: copy,
            duration_ms: half,
        });
    }
    encode_animated_webp_from_frames(frames)
}

#[uniffi::export]
pub fn validate_whatsapp_webp_bytes(
    webp_bytes: Vec<u8>,
    require_animated: bool,
) -> Result<FfiValidatedWebp, FfiStikError> {
    let info = validate_whatsapp_webp(&webp_bytes, require_animated)
        .map_err(|e| map_prefixed_error(e, "sticker-too-large"))?;
    Ok(FfiValidatedWebp {
        width: info.width,
        height: info.height,
        animated: info.animated,
        has_alpha: info.has_alpha,
        frame_count: info.frame_count as u32,
        total_duration_ms: info.total_duration_ms,
        byte_len: info.byte_len as u32,
    })
}

#[uniffi::export]
pub fn sniff_audio_format_fixed(bytes: Vec<u8>) -> Result<String, FfiStikError> {
    let fmt = sniff_audio_fixed(&bytes)?;
    Ok(audio_format_str(fmt).to_string())
}

#[uniffi::export]
pub fn probe_audio_and_peaks(bytes: Vec<u8>) -> Result<FfiAudioProbeWithPeaks, FfiStikError> {
    let fixed_fmt = sniff_audio_fixed(&bytes)?;
    let probe = probe_audio(&bytes).map_err(|e| map_prefixed_error(e, "unsupported-audio"))?;
    let peaks =
        compute_waveform_peaks(&bytes).map_err(|e| map_prefixed_error(e, "unsupported-audio"))?;
    Ok(FfiAudioProbeWithPeaks {
        format: audio_format_str(fixed_fmt).to_string(),
        duration_ms: probe.duration_ms,
        sample_rate: probe.sample_rate,
        channels: probe.channels,
        mins: peaks.mins,
        maxs: peaks.maxs,
    })
}

#[uniffi::export]
pub fn render_synced_wav(
    bytes: Vec<u8>,
    start_ms: u32,
    end_ms: u32,
    volume: f32,
    audio_offset_ms: u32,
    target_duration_ms: u32,
) -> Result<Vec<u8>, FfiStikError> {
    let safe_volume = if volume.is_finite() {
        volume.clamp(0.0, 1.0)
    } else {
        1.0
    };
    let clamped_target = target_duration_ms.clamp(MIN_TRIM_DURATION_MS, DEFAULT_VIDEO_MAX_MS);
    let safe_end = end_ms.min(start_ms.saturating_add(DEFAULT_VIDEO_MAX_MS));
    let pcm = render_synced_pcm_48k(
        &bytes,
        start_ms,
        safe_end,
        safe_volume,
        audio_offset_ms,
        clamped_target,
    )
    .map_err(|e| map_prefixed_error(e, "trim-out-of-range"))?;
    Ok(encode_wav_pcm16(&pcm))
}

#[uniffi::export]
pub fn render_trimmed_pcm_s16le(
    bytes: Vec<u8>,
    start_ms: u32,
    end_ms: u32,
    volume: f32,
    max_allowed_ms: u32,
) -> Result<Vec<u8>, FfiStikError> {
    let safe_volume = if volume.is_finite() {
        volume.clamp(0.0, 1.0)
    } else {
        1.0
    };
    let pcm = render_trimmed_pcm_48k(&bytes, start_ms, end_ms, safe_volume, max_allowed_ms)
        .map_err(|e| map_prefixed_error(e, "trim-out-of-range"))?;
    let mut out = Vec::with_capacity(pcm.samples.len() * 2);
    for &s in &pcm.samples {
        let q = (s.clamp(-1.0, 1.0) * 32767.0).round() as i16;
        out.extend_from_slice(&q.to_le_bytes());
    }
    Ok(out)
}

#[uniffi::export]
pub fn validate_zip_entry_path_strict(entry: String) -> Result<(), FfiStikError> {
    if let Some((_, file_name)) = entry.split_once('/') {
        if file_name == "." || file_name == ".." {
            return Err(fail("package-invalid", format!("Disallowed zip entry: {entry}")));
        }
    }
    validate_zip_entry_path(&entry).map_err(|e| map_prefixed_error(e, "package-invalid"))
}

#[uniffi::export]
pub fn read_project_zip(zip_bytes: Vec<u8>) -> Result<Vec<FfiZipEntry>, FfiStikError> {
    let map = read_zip_package(&zip_bytes).map_err(|e| map_prefixed_error(e, "package-invalid"))?;
    let mut entries = Vec::with_capacity(map.len());
    for (path, bytes) in map {
        validate_zip_entry_path_strict(path.clone())?;
        entries.push(FfiZipEntry { path, bytes });
    }
    entries.sort_by(|a, b| a.path.cmp(&b.path));
    Ok(entries)
}

#[uniffi::export]
pub fn write_project_zip(entries: Vec<FfiZipEntry>) -> Result<Vec<u8>, FfiStikError> {
    if entries.len() > MAX_PACKAGE_FILES {
        return Err(fail("package-invalid", "Too many zip entries"));
    }
    for entry in &entries {
        validate_zip_entry_path_strict(entry.path.clone())?;
    }
    let refs: Vec<(&str, &[u8])> = entries
        .iter()
        .map(|e| (e.path.as_str(), e.bytes.as_slice()))
        .collect();
    write_zip_bytes(&refs).map_err(|e| map_prefixed_error(e, "package-invalid"))
}

#[uniffi::export]
pub fn sha256_hex(bytes: Vec<u8>) -> String {
    let mut hasher = Sha256::new();
    hasher.update(&bytes);
    let digest = hasher.finalize();
    let mut hex = String::with_capacity(64);
    for byte in digest {
        use std::fmt::Write;
        let _ = write!(hex, "{byte:02x}");
    }
    hex
}

#[cfg(test)]
mod tests {
    use super::*;
    use gif::{Encoder, Frame, Repeat};
    use image::DynamicImage;

    fn make_wav_pcm(duration_ms: u32) -> Vec<u8> {
        let samples = (48_000 * duration_ms as usize) / 1000;
        let pcm = stiksound_audio_engine::PcmMono48k {
            sample_rate: 48_000,
            channels: 1,
            samples: vec![0.25f32; samples],
            duration_ms,
        };
        encode_wav_pcm16(&pcm)
    }

    #[test]
    fn adts_aac_is_not_misclassified_as_mp3() {
        let mut fake_adts = vec![0u8; 32];
        fake_adts[0] = 0xFF;
        fake_adts[1] = 0xF1; // MPEG-4 ADTS without CRC
        assert_eq!(sniff_audio_format_fixed(fake_adts).unwrap(), "aac");

        let mut fake_mp3 = vec![0u8; 32];
        fake_mp3[0] = 0xFF;
        fake_mp3[1] = 0xFB; // MPEG-1 Layer 3
        assert_eq!(sniff_audio_format_fixed(fake_mp3).unwrap(), "mp3");
    }

    #[test]
    fn nan_volume_defaults_to_unity_without_muting() {
        let wav = make_wav_pcm(500);
        let rendered = render_synced_wav(wav, 0, 500, f32::NAN, 0, 500).unwrap();
        // Sample bytes start after 44-byte WAV header; verify non-zero PCM output.
        assert!(rendered[44..].iter().any(|&b| b != 0));
    }

    #[test]
    fn strict_zip_entry_rejects_dot_under_assets() {
        assert!(validate_zip_entry_path_strict("assets/.".to_string()).is_err());
        assert!(validate_zip_entry_path_strict("assets/..".to_string()).is_err());
        assert!(validate_zip_entry_path_strict("assets/stk_abc.png".to_string()).is_ok());
    }

    #[test]
    fn wide_gif_crop_and_trim_produces_valid_animated_webp() {
        let mut gif_buf = Vec::new();
        {
            let mut enc = Encoder::new(&mut gif_buf, 160, 80, &[]).unwrap();
            enc.set_repeat(Repeat::Infinite).unwrap();
            for c in [0u8, 120, 220] {
                let pixels = vec![c; 160 * 80 * 4];
                let mut frame = Frame::from_rgba_speed(160, 80, &mut pixels.clone(), 10);
                frame.delay = 10; // 100 ms
                enc.write_frame(&frame).unwrap();
            }
        }
        let webp = encode_animated_webp_from_gif(gif_buf, 0.8, 0.5, 1.5, 0, 1200).unwrap();
        let validated = validate_whatsapp_webp_bytes(webp, true).unwrap();
        assert_eq!(validated.width, 512);
        assert_eq!(validated.height, 512);
        assert!(validated.animated);
        assert!(validated.byte_len <= 512_000);
    }

    #[test]
    fn non_square_png_crop_respects_zoom_and_matte() {
        let img = RgbaImage::from_pixel(200, 100, Rgba([0, 255, 0, 128]));
        let mut png_bytes = Cursor::new(Vec::new());
        DynamicImage::ImageRgba8(img)
            .write_to(&mut png_bytes, ImgFmt::Png)
            .unwrap();
        let rendered = render_cropped_sticker_rgba(
            png_bytes.into_inner(),
            0.5,
            0.5,
            1.0,
            true,
            Some("#FFFFFF".to_string()),
        )
        .unwrap();
        assert_eq!(rendered.width, 512);
        assert_eq!(rendered.height, 512);
        assert_eq!(rendered.rgba[3], 255);
    }
}
