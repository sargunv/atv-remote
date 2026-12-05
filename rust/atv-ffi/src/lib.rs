//! Thin UniFFI bridge exposing `domusd`'s pure-Rust `atv` crate to Android Kotlin.

use std::sync::Arc;

use atv::opack::OpackValue;
use tokio::sync::{Mutex, broadcast, watch};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum AtvError {
    #[error("{detail}")]
    Protocol { detail: String },
}

impl From<anyhow::Error> for AtvError {
    fn from(err: anyhow::Error) -> Self {
        Self::Protocol {
            detail: format!("{err:#}"),
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiRemoteButton {
    Up,
    Down,
    Left,
    Right,
    Menu,
    Select,
    Home,
    VolumeUp,
    VolumeDown,
    Siri,
    Screensaver,
    Sleep,
    Wake,
    PlayPause,
    ChannelIncrement,
    ChannelDecrement,
    Guide,
    PageUp,
    PageDown,
}

impl From<FfiRemoteButton> for atv::RemoteButton {
    fn from(b: FfiRemoteButton) -> Self {
        match b {
            FfiRemoteButton::Up => Self::Up,
            FfiRemoteButton::Down => Self::Down,
            FfiRemoteButton::Left => Self::Left,
            FfiRemoteButton::Right => Self::Right,
            FfiRemoteButton::Menu => Self::Menu,
            FfiRemoteButton::Select => Self::Select,
            FfiRemoteButton::Home => Self::Home,
            FfiRemoteButton::VolumeUp => Self::VolumeUp,
            FfiRemoteButton::VolumeDown => Self::VolumeDown,
            FfiRemoteButton::Siri => Self::Siri,
            FfiRemoteButton::Screensaver => Self::Screensaver,
            FfiRemoteButton::Sleep => Self::Sleep,
            FfiRemoteButton::Wake => Self::Wake,
            FfiRemoteButton::PlayPause => Self::PlayPause,
            FfiRemoteButton::ChannelIncrement => Self::ChannelIncrement,
            FfiRemoteButton::ChannelDecrement => Self::ChannelDecrement,
            FfiRemoteButton::Guide => Self::Guide,
            FfiRemoteButton::PageUp => Self::PageUp,
            FfiRemoteButton::PageDown => Self::PageDown,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiTouchPhase {
    Press,
    Hold,
    Release,
    Click,
}

impl From<FfiTouchPhase> for atv::TouchAction {
    fn from(p: FfiTouchPhase) -> Self {
        match p {
            FfiTouchPhase::Press => Self::Press,
            FfiTouchPhase::Hold => Self::Hold,
            FfiTouchPhase::Release => Self::Release,
            FfiTouchPhase::Click => Self::Click,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiPowerState {
    Unknown,
    Asleep,
    Screensaver,
    Awake,
    Idle,
}

impl From<atv::PowerState> for FfiPowerState {
    fn from(s: atv::PowerState) -> Self {
        match s {
            atv::PowerState::Unknown => Self::Unknown,
            atv::PowerState::Asleep => Self::Asleep,
            atv::PowerState::Screensaver => Self::Screensaver,
            atv::PowerState::Awake => Self::Awake,
            atv::PowerState::Idle => Self::Idle,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiPlaybackState {
    Idle,
    Playing,
    Paused,
    Stopped,
    Seeking,
}

impl From<atv::PlaybackState> for FfiPlaybackState {
    fn from(s: atv::PlaybackState) -> Self {
        match s {
            atv::PlaybackState::Idle => Self::Idle,
            atv::PlaybackState::Playing => Self::Playing,
            atv::PlaybackState::Paused => Self::Paused,
            atv::PlaybackState::Stopped => Self::Stopped,
            atv::PlaybackState::Seeking => Self::Seeking,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiKeyboardType {
    Default,
    AsciiCapable,
    NumbersAndPunctuation,
    Url,
    NumberPad,
    PhonePad,
    NamePhonePad,
    EmailAddress,
    DecimalPad,
    Twitter,
    WebSearch,
    AsciiCapableNumberPad,
}

impl From<atv::KeyboardType> for FfiKeyboardType {
    fn from(k: atv::KeyboardType) -> Self {
        match k {
            atv::KeyboardType::AsciiCapable => Self::AsciiCapable,
            atv::KeyboardType::NumbersAndPunctuation => Self::NumbersAndPunctuation,
            atv::KeyboardType::Url => Self::Url,
            atv::KeyboardType::NumberPad => Self::NumberPad,
            atv::KeyboardType::PhonePad => Self::PhonePad,
            atv::KeyboardType::NamePhonePad => Self::NamePhonePad,
            atv::KeyboardType::EmailAddress => Self::EmailAddress,
            atv::KeyboardType::DecimalPad => Self::DecimalPad,
            atv::KeyboardType::Twitter => Self::Twitter,
            atv::KeyboardType::WebSearch => Self::WebSearch,
            atv::KeyboardType::AsciiCapableNumberPad => Self::AsciiCapableNumberPad,
            atv::KeyboardType::Default | atv::KeyboardType::Unknown(_) => Self::Default,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiReturnKeyType {
    Default,
    Go,
    Google,
    Join,
    Next,
    Route,
    Search,
    Send,
    Yahoo,
    Done,
    EmergencyCall,
    Continue,
}

impl From<atv::ReturnKeyType> for FfiReturnKeyType {
    fn from(r: atv::ReturnKeyType) -> Self {
        match r {
            atv::ReturnKeyType::Go => Self::Go,
            atv::ReturnKeyType::Google => Self::Google,
            atv::ReturnKeyType::Join => Self::Join,
            atv::ReturnKeyType::Next => Self::Next,
            atv::ReturnKeyType::Route => Self::Route,
            atv::ReturnKeyType::Search => Self::Search,
            atv::ReturnKeyType::Send => Self::Send,
            atv::ReturnKeyType::Yahoo => Self::Yahoo,
            atv::ReturnKeyType::Done => Self::Done,
            atv::ReturnKeyType::EmergencyCall => Self::EmergencyCall,
            atv::ReturnKeyType::Continue => Self::Continue,
            atv::ReturnKeyType::Default | atv::ReturnKeyType::Unknown(_) => Self::Default,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiTextInputSession {
    pub session_uuid_hex: String,
    pub text: String,
    pub is_secure: bool,
    pub keyboard_type: FfiKeyboardType,
    pub return_key_type: FfiReturnKeyType,
    pub text_content_type: Option<String>,
    pub title: Option<String>,
    pub prompt: Option<String>,
    pub bundle_id: Option<String>,
    pub app_name: Option<String>,
    pub associated_domains: Vec<String>,
}

impl From<atv::TextInputSession> for FfiTextInputSession {
    fn from(s: atv::TextInputSession) -> Self {
        Self {
            session_uuid_hex: hex::encode(&s.session_uuid),
            text: s.text,
            is_secure: s.traits.is_secure,
            keyboard_type: s
                .traits
                .keyboard_type
                .map(Into::into)
                .unwrap_or(FfiKeyboardType::Default),
            return_key_type: s
                .traits
                .return_key_type
                .map(Into::into)
                .unwrap_or(FfiReturnKeyType::Default),
            text_content_type: s.traits.text_content_type,
            title: s.traits.title,
            prompt: s.traits.prompt,
            bundle_id: s.traits.bundle_id,
            app_name: s.traits.app_name,
            associated_domains: s.traits.associated_domains,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiAppInfo {
    pub bundle_id: String,
    pub name: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiUserAccount {
    pub account_id: String,
    pub name: String,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiCompanionEvent {
    PowerState { state: FfiPowerState },
    MediaControlFlags { flags: u64 },
    TextInputStarted { session: FfiTextInputSession },
    TextInputUpdated { session: FfiTextInputSession },
    TextInputStopped,
    SiriEndpoint,
    Disconnected { reason: String },
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiNowPlaying {
    pub state: FfiPlaybackState,
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub app_id: Option<String>,
    pub app_name: Option<String>,
    pub duration_secs: Option<f64>,
    pub elapsed_secs: Option<f64>,
    pub elapsed_timestamp_secs: Option<f64>,
    pub playback_rate: Option<f32>,
    pub artwork_bytes: Option<Vec<u8>>,
    pub artwork_mime_type: Option<String>,
    pub supports_absolute_volume: bool,
    pub volume_level: Option<f32>,
}

fn build_ffi_now_playing(
    np: &atv::NowPlaying,
    art: Option<&atv::Artwork>,
    vol: &atv::MrpVolumeState,
) -> FfiNowPlaying {
    FfiNowPlaying {
        state: np.state.into(),
        title: np.title.clone(),
        artist: np.artist.clone(),
        album: np.album.clone(),
        app_id: np.app_id.clone(),
        app_name: np.app_name.clone(),
        duration_secs: np.duration_secs,
        elapsed_secs: np.elapsed_secs,
        elapsed_timestamp_secs: np.elapsed_timestamp,
        playback_rate: np.playback_rate,
        artwork_bytes: art.map(|a| a.data.clone()),
        artwork_mime_type: art
            .and_then(|a| a.mime_type.clone())
            .or_else(|| np.artwork_mime_type.clone()),
        supports_absolute_volume: vol.available && vol.capabilities.supports_absolute(),
        volume_level: vol.volume,
    }
}

// ---------------------------------------------------------------------------
// Pairing Handles
// ---------------------------------------------------------------------------

#[derive(uniffi::Object)]
pub struct FfiCompanionPairing {
    inner: Mutex<Option<atv::CompanionPairing>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiCompanionPairing {
    pub async fn finish(&self, pin: String, display_name: String) -> Result<String, AtvError> {
        let pairing = self
            .inner
            .lock()
            .await
            .take()
            .ok_or_else(|| AtvError::Protocol {
                detail: "Pairing session already completed or cancelled".into(),
            })?;
        let creds = pairing.finish(&pin, &display_name).await?;
        Ok(creds.to_credential_string())
    }

    pub async fn cancel(&self) {
        let _ = self.inner.lock().await.take();
    }
}

#[derive(uniffi::Object)]
pub struct FfiAirPlayPairing {
    inner: Mutex<Option<atv::AirPlayPairing>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiAirPlayPairing {
    pub async fn finish(&self, pin: String, display_name: String) -> Result<String, AtvError> {
        let pairing = self
            .inner
            .lock()
            .await
            .take()
            .ok_or_else(|| AtvError::Protocol {
                detail: "AirPlay pairing session already completed or cancelled".into(),
            })?;
        let creds = pairing.finish(&pin, Some(&display_name)).await?;
        Ok(creds.to_credential_string())
    }

    pub async fn cancel(&self) {
        let _ = self.inner.lock().await.take();
    }
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn start_companion_pairing(
    host: String,
    port: u16,
) -> Result<Arc<FfiCompanionPairing>, AtvError> {
    let pairing = atv::CompanionPairing::start(&host, port).await?;
    Ok(Arc::new(FfiCompanionPairing {
        inner: Mutex::new(Some(pairing)),
    }))
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn start_airplay_pairing(
    host: String,
    port: u16,
) -> Result<Arc<FfiAirPlayPairing>, AtvError> {
    let pairing = atv::AirPlayPairing::start(&host, port).await?;
    Ok(Arc::new(FfiAirPlayPairing {
        inner: Mutex::new(Some(pairing)),
    }))
}

// ---------------------------------------------------------------------------
// Live Companion Link Client
// ---------------------------------------------------------------------------

#[derive(uniffi::Object)]
pub struct FfiCompanionClient {
    client: atv::CompanionClient,
    events: Mutex<broadcast::Receiver<atv::CompanionEvent>>,
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn connect_companion(
    host: String,
    port: u16,
    credentials: String,
    client_name: String,
) -> Result<Arc<FfiCompanionClient>, AtvError> {
    let creds = atv::HapCredentials::parse(&credentials)?;
    let client = atv::CompanionClient::connect(&host, port, &creds, &client_name).await?;
    let events = client.subscribe();
    Ok(Arc::new(FfiCompanionClient {
        client,
        events: Mutex::new(events),
    }))
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiCompanionClient {
    pub async fn next_event(&self) -> Option<FfiCompanionEvent> {
        let mut rx = self.events.lock().await;
        loop {
            match rx.recv().await {
                Ok(atv::CompanionEvent::PowerState(state)) => {
                    return Some(FfiCompanionEvent::PowerState {
                        state: state.into(),
                    });
                }
                Ok(atv::CompanionEvent::MediaControlFlags(flags)) => {
                    return Some(FfiCompanionEvent::MediaControlFlags {
                        flags: flags.bits(),
                    });
                }
                Ok(atv::CompanionEvent::TextInputStarted(session)) => {
                    return Some(FfiCompanionEvent::TextInputStarted {
                        session: session.into(),
                    });
                }
                Ok(atv::CompanionEvent::TextInputUpdated(session)) => {
                    return Some(FfiCompanionEvent::TextInputUpdated {
                        session: session.into(),
                    });
                }
                Ok(atv::CompanionEvent::TextInputStopped) => {
                    return Some(FfiCompanionEvent::TextInputStopped);
                }
                Ok(atv::CompanionEvent::SiriEndpoint) => {
                    return Some(FfiCompanionEvent::SiriEndpoint);
                }
                Ok(atv::CompanionEvent::Disconnected(reason)) => {
                    return Some(FfiCompanionEvent::Disconnected { reason });
                }
                Ok(atv::CompanionEvent::Event { .. }) => continue,
                Err(broadcast::error::RecvError::Lagged(_)) => continue,
                Err(broadcast::error::RecvError::Closed) => return None,
            }
        }
    }

    pub async fn press_button(
        &self,
        button: FfiRemoteButton,
        hold_ms: u64,
    ) -> Result<(), AtvError> {
        self.client
            .press_button_with_duration(button.into(), hold_ms)
            .await?;
        Ok(())
    }

    pub async fn hid_command(&self, down: bool, button: FfiRemoteButton) -> Result<(), AtvError> {
        self.client.hid_command(down, button.into()).await?;
        Ok(())
    }

    pub async fn touch(&self, x: u16, y: u16, phase: FfiTouchPhase) -> Result<(), AtvError> {
        self.client.touch(x, y, phase.into()).await?;
        Ok(())
    }

    pub async fn touch_at(
        &self,
        x: u16,
        y: u16,
        phase: FfiTouchPhase,
        timestamp_ns: u64,
    ) -> Result<(), AtvError> {
        self.client
            .touch_at(x, y, phase.into(), timestamp_ns)
            .await?;
        Ok(())
    }

    pub async fn click(&self) -> Result<(), AtvError> {
        self.client.click().await?;
        Ok(())
    }

    pub async fn siri_start(&self) -> Result<(), AtvError> {
        self.client.siri_start().await?;
        Ok(())
    }

    pub async fn siri_audio(
        &self,
        opus_data: Vec<u8>,
        gain: f32,
        packet_sizes: Vec<u32>,
    ) -> Result<(), AtvError> {
        self.client
            .siri_audio(opus_data, gain, &packet_sizes)
            .await?;
        Ok(())
    }

    pub async fn siri_stop(&self) -> Result<(), AtvError> {
        self.client.siri_stop().await?;
        Ok(())
    }

    pub async fn power_state(&self) -> Result<FfiPowerState, AtvError> {
        Ok(self.client.power_state().await?.into())
    }

    pub async fn wake(&self) -> Result<(), AtvError> {
        self.client.wake().await?;
        Ok(())
    }

    pub async fn sleep(&self) -> Result<(), AtvError> {
        self.client.sleep().await?;
        Ok(())
    }

    pub async fn app_list(&self) -> Result<Vec<FfiAppInfo>, AtvError> {
        let apps = self.client.app_list().await?;
        Ok(apps
            .into_iter()
            .map(|a| FfiAppInfo {
                bundle_id: a.bundle_id,
                name: a.name,
            })
            .collect())
    }

    pub async fn launch_app(&self, bundle_id_or_url: String) -> Result<(), AtvError> {
        self.client.launch_app(&bundle_id_or_url).await?;
        Ok(())
    }

    pub async fn account_list(&self) -> Result<Vec<FfiUserAccount>, AtvError> {
        let accounts = self.client.account_list().await?;
        Ok(accounts
            .into_iter()
            .map(|a| FfiUserAccount {
                account_id: a.account_id,
                name: a.name,
            })
            .collect())
    }

    pub async fn switch_account(&self, account_id: String) -> Result<(), AtvError> {
        self.client.switch_account(&account_id).await?;
        Ok(())
    }

    pub async fn get_volume(&self) -> Result<f32, AtvError> {
        Ok(self.client.get_volume().await?)
    }

    pub async fn set_volume(&self, level: f32) -> Result<(), AtvError> {
        self.client.set_volume(level).await?;
        Ok(())
    }

    pub async fn skip_by(&self, seconds: f64) -> Result<(), AtvError> {
        self.client.skip_by(seconds).await?;
        Ok(())
    }

    pub async fn get_captions_enabled(&self) -> Result<Option<bool>, AtvError> {
        let resp = self.client.get_caption_settings().await?;
        // tvOS Companion `_mcs`: 1 = off, 2 = auto/muted, 3 = on
        let mode = resp.get("_mcs").and_then(OpackValue::as_u64);
        Ok(mode.map(|m| m == 3))
    }

    pub async fn set_captions_enabled(&self, enabled: bool) -> Result<(), AtvError> {
        // Modern tvOS (17+) honors Companion `ToggleCaptions` (`CaptionsEnabled = "YES"/"NO"`);
        // send both modern `ToggleCaptions` and legacy `_mcc = 13` (`_mcs = 3/1`), matching
        // Apple's `TVRCRPCompanionLinkClientWrapper sendButtonEvent:`.
        let modern = self.client.toggle_captions(enabled).await;
        let mode: u64 = if enabled { 3 } else { 1 };
        let legacy = self
            .client
            .set_caption_settings(OpackValue::dict([("_mcs", OpackValue::from(mode))]))
            .await;
        if modern.is_err() && legacy.is_err() {
            modern?;
        }
        Ok(())
    }

    pub async fn current_text_input(&self) -> Option<FfiTextInputSession> {
        self.client.current_text_input().map(Into::into)
    }

    pub async fn text_input_refresh(&self) -> Result<Option<FfiTextInputSession>, AtvError> {
        Ok(self.client.text_input_refresh().await?.map(Into::into))
    }

    pub async fn text_input_insert(&self, text: String) -> Result<(), AtvError> {
        self.client.text_input_insert(&text).await?;
        Ok(())
    }

    pub async fn text_input_delete_backward(&self, count: u32) -> Result<(), AtvError> {
        self.client
            .text_input_delete_backward(count as usize)
            .await?;
        Ok(())
    }

    pub async fn text_input_set(&self, text: String) -> Result<(), AtvError> {
        self.client.text_input_set(&text).await?;
        Ok(())
    }

    pub async fn text_input_clear(&self) -> Result<(), AtvError> {
        self.client.text_input_clear().await?;
        Ok(())
    }

    pub async fn text_input_submit(&self) -> Result<(), AtvError> {
        self.client.text_input_submit().await?;
        Ok(())
    }

    pub async fn disconnect(&self) {
        let _ = self.client.disconnect().await;
    }
}

// ---------------------------------------------------------------------------
// Live AirPlay 2 / Tunneled MRP Client
// ---------------------------------------------------------------------------

struct AirPlayWatches {
    now_playing: watch::Receiver<atv::NowPlaying>,
    artwork: watch::Receiver<Option<atv::Artwork>>,
    volume: watch::Receiver<atv::MrpVolumeState>,
    emitted_initial: bool,
    last_artwork_request_id: Option<String>,
}

#[derive(uniffi::Object)]
pub struct FfiAirPlayClient {
    client: atv::AirPlayMrpClient,
    watches: Mutex<AirPlayWatches>,
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn connect_airplay(
    host: String,
    port: u16,
    credentials: String,
    client_name: String,
) -> Result<Arc<FfiAirPlayClient>, AtvError> {
    let creds = atv::HapCredentials::parse(&credentials)?;
    let client = atv::AirPlayMrpClient::connect(&host, port, &creds, &client_name).await?;
    let watches = AirPlayWatches {
        now_playing: client.now_playing_watch(),
        artwork: client.artwork_watch(),
        volume: client.volume_watch(),
        emitted_initial: false,
        last_artwork_request_id: None,
    };
    Ok(Arc::new(FfiAirPlayClient {
        client,
        watches: Mutex::new(watches),
    }))
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiAirPlayClient {
    pub async fn next_now_playing(&self) -> Option<FfiNowPlaying> {
        let mut guard = self.watches.lock().await;
        let AirPlayWatches {
            now_playing,
            artwork,
            volume,
            emitted_initial,
            last_artwork_request_id,
        } = &mut *guard;

        if !*emitted_initial {
            *emitted_initial = true;
        } else {
            let changed = tokio::select! {
                res = now_playing.changed() => res.is_ok(),
                res = artwork.changed() => res.is_ok(),
                res = volume.changed() => res.is_ok(),
            };
            if !changed {
                return None;
            }
        }

        let np = now_playing.borrow_and_update().clone();
        let mut art = artwork.borrow_and_update().clone();
        let vol = volume.borrow_and_update().clone();

        // Automatically fetch cover art once per track if tvOS marked artwork available.
        let track_key = np.artwork_id.clone().or_else(|| np.title.clone());
        if np.artwork_available && art.is_none() && track_key != *last_artwork_request_id {
            *last_artwork_request_id = track_key;
            if let Ok(Some(fetched)) = self.client.fetch_artwork(600.0, 600.0).await {
                art = Some(fetched);
            }
        }

        Some(build_ffi_now_playing(&np, art.as_ref(), &vol))
    }

    pub async fn set_volume(&self, level: f32) -> Result<(), AtvError> {
        self.client.set_volume(level).await?;
        Ok(())
    }

    pub async fn play(&self) -> Result<(), AtvError> {
        self.client.send_command(atv::MrpCommand::Play).await?;
        Ok(())
    }

    pub async fn pause(&self) -> Result<(), AtvError> {
        self.client.send_command(atv::MrpCommand::Pause).await?;
        Ok(())
    }

    pub async fn toggle_play_pause(&self) -> Result<(), AtvError> {
        self.client
            .send_command(atv::MrpCommand::TogglePlayPause)
            .await?;
        Ok(())
    }

    pub async fn stop(&self) -> Result<(), AtvError> {
        self.client.send_command(atv::MrpCommand::Stop).await?;
        Ok(())
    }

    pub async fn next_track(&self) -> Result<(), AtvError> {
        self.client.send_command(atv::MrpCommand::NextTrack).await?;
        Ok(())
    }

    pub async fn previous_track(&self) -> Result<(), AtvError> {
        self.client
            .send_command(atv::MrpCommand::PreviousTrack)
            .await?;
        Ok(())
    }

    pub async fn skip_forward(&self, seconds: f32) -> Result<(), AtvError> {
        self.client
            .send_command(atv::MrpCommand::SkipForward(seconds))
            .await?;
        Ok(())
    }

    pub async fn skip_backward(&self, seconds: f32) -> Result<(), AtvError> {
        self.client
            .send_command(atv::MrpCommand::SkipBackward(seconds))
            .await?;
        Ok(())
    }

    pub async fn seek_to(&self, seconds: f64) -> Result<(), AtvError> {
        self.client
            .send_command(atv::MrpCommand::SeekToPosition(seconds))
            .await?;
        Ok(())
    }

    pub async fn request_artwork(&self, width: f64, height: f64) -> Result<(), AtvError> {
        let _ = self.client.fetch_artwork(width, height).await?;
        Ok(())
    }

    pub async fn disconnect(&self) {
        self.client.disconnect();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_remote_buttons_cleanly() {
        let btn: atv::RemoteButton = FfiRemoteButton::PlayPause.into();
        assert_eq!(btn, atv::RemoteButton::PlayPause);
    }
}
