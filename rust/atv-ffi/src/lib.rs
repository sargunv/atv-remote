//! Thin UniFFI bridge exposing the pure-Rust `ratv` crate to Android Kotlin.

use std::sync::Arc;

use tokio::sync::{Mutex, broadcast, watch};

uniffi::setup_scaffolding!();

/// Errors surfaced to Kotlin, grouped by what the user can do about them.
///
/// `detail` carries the underlying `ratv` message for logs. It can contain
/// protocol jargon and LAN addresses, so the app must not show it to users.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum AtvError {
    /// The Apple TV did not answer in time.
    #[error("{detail}")]
    Timeout { detail: String },
    /// The Apple TV refused the connection or the network has no route to it.
    #[error("{detail}")]
    Unreachable { detail: String },
    /// An established connection closed or reset.
    #[error("{detail}")]
    ConnectionLost { detail: String },
    /// Wrong PIN, or the Apple TV no longer accepts the saved credentials.
    #[error("{detail}")]
    AuthenticationFailed { detail: String },
    /// The Apple TV is busy or rate-limiting pairing attempts.
    #[error("{detail}")]
    Busy { detail: String },
    /// Any other failure, such as a malformed or unexpected response.
    #[error("{detail}")]
    Protocol { detail: String },
}

impl From<ratv::companion::Error> for AtvError {
    fn from(err: ratv::companion::Error) -> Self {
        use ratv::companion::Error as E;
        let detail = err.to_string();
        match err {
            E::Io(io) => Self::from_io(&io, detail),
            E::Hap(hap) => Self::from_hap(&hap, detail),
            E::Timeout(_) => Self::Timeout { detail },
            E::Closed(_) => Self::ConnectionLost { detail },
            _ => Self::Protocol { detail },
        }
    }
}

impl From<ratv::airplay::Error> for AtvError {
    fn from(err: ratv::airplay::Error) -> Self {
        use ratv::airplay::Error as E;
        let detail = err.to_string();
        match err {
            E::Io(io) => Self::from_io(&io, detail),
            E::Hap(hap) => Self::from_hap(&hap, detail),
            E::Timeout => Self::Timeout { detail },
            E::SessionClosed => Self::ConnectionLost { detail },
            // 470 is AirPlay's "Connection Authorization Required".
            E::HttpStatus {
                status: 401 | 403 | 470,
                ..
            } => Self::AuthenticationFailed { detail },
            E::HttpStatus { status: 503, .. } => Self::Busy { detail },
            _ => Self::Protocol { detail },
        }
    }
}

impl From<ratv::hap::Error> for AtvError {
    fn from(err: ratv::hap::Error) -> Self {
        let detail = err.to_string();
        Self::from_hap(&err, detail)
    }
}

impl AtvError {
    fn from_io(err: &std::io::Error, detail: String) -> Self {
        use std::io::ErrorKind as K;
        match err.kind() {
            K::TimedOut => Self::Timeout { detail },
            K::ConnectionRefused
            | K::HostUnreachable
            | K::NetworkUnreachable
            | K::NetworkDown
            | K::AddrNotAvailable => Self::Unreachable { detail },
            K::ConnectionReset
            | K::ConnectionAborted
            | K::BrokenPipe
            | K::NotConnected
            | K::UnexpectedEof => Self::ConnectionLost { detail },
            _ => Self::Protocol { detail },
        }
    }

    fn from_hap(err: &ratv::hap::Error, detail: String) -> Self {
        use ratv::hap::Error as E;
        match err {
            E::Io(io) => Self::from_io(io, detail),
            E::UnexpectedEof => Self::ConnectionLost { detail },
            // Codes from HAP's TLV8 error table: 0x02 Authentication, 0x03 BackOff,
            // 0x04 MaxPeers, 0x05 MaxTries, 0x06 Unavailable, 0x07 Busy.
            E::HapStatus { code: 0x02, .. } => Self::AuthenticationFailed { detail },
            E::HapStatus {
                code: 0x03..=0x07, ..
            } => Self::Busy { detail },
            E::Srp(_)
            | E::Signature(_)
            | E::DeviceIdMismatch
            | E::InvalidCredentials(_)
            | E::InvalidHex(_) => Self::AuthenticationFailed { detail },
            _ => Self::Protocol { detail },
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
    Mute,
    Power,
}

impl From<FfiRemoteButton> for ratv::RemoteButton {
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
            FfiRemoteButton::Mute => Self::Mute,
            FfiRemoteButton::Power => Self::Power,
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

impl From<FfiTouchPhase> for ratv::TouchAction {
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

impl From<ratv::PowerState> for FfiPowerState {
    fn from(s: ratv::PowerState) -> Self {
        match s {
            ratv::PowerState::Unknown => Self::Unknown,
            ratv::PowerState::Asleep => Self::Asleep,
            ratv::PowerState::Screensaver => Self::Screensaver,
            ratv::PowerState::Awake => Self::Awake,
            ratv::PowerState::Idle => Self::Idle,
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

impl From<ratv::PlaybackState> for FfiPlaybackState {
    fn from(s: ratv::PlaybackState) -> Self {
        match s {
            ratv::PlaybackState::Idle => Self::Idle,
            ratv::PlaybackState::Playing => Self::Playing,
            ratv::PlaybackState::Paused => Self::Paused,
            ratv::PlaybackState::Stopped => Self::Stopped,
            ratv::PlaybackState::Seeking => Self::Seeking,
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

impl From<ratv::KeyboardType> for FfiKeyboardType {
    fn from(k: ratv::KeyboardType) -> Self {
        match k {
            ratv::KeyboardType::AsciiCapable => Self::AsciiCapable,
            ratv::KeyboardType::NumbersAndPunctuation => Self::NumbersAndPunctuation,
            ratv::KeyboardType::Url => Self::Url,
            ratv::KeyboardType::NumberPad => Self::NumberPad,
            ratv::KeyboardType::PhonePad => Self::PhonePad,
            ratv::KeyboardType::NamePhonePad => Self::NamePhonePad,
            ratv::KeyboardType::EmailAddress => Self::EmailAddress,
            ratv::KeyboardType::DecimalPad => Self::DecimalPad,
            ratv::KeyboardType::Twitter => Self::Twitter,
            ratv::KeyboardType::WebSearch => Self::WebSearch,
            ratv::KeyboardType::AsciiCapableNumberPad => Self::AsciiCapableNumberPad,
            ratv::KeyboardType::Default | ratv::KeyboardType::Unknown(_) => Self::Default,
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

impl From<ratv::ReturnKeyType> for FfiReturnKeyType {
    fn from(r: ratv::ReturnKeyType) -> Self {
        match r {
            ratv::ReturnKeyType::Go => Self::Go,
            ratv::ReturnKeyType::Google => Self::Google,
            ratv::ReturnKeyType::Join => Self::Join,
            ratv::ReturnKeyType::Next => Self::Next,
            ratv::ReturnKeyType::Route => Self::Route,
            ratv::ReturnKeyType::Search => Self::Search,
            ratv::ReturnKeyType::Send => Self::Send,
            ratv::ReturnKeyType::Yahoo => Self::Yahoo,
            ratv::ReturnKeyType::Done => Self::Done,
            ratv::ReturnKeyType::EmergencyCall => Self::EmergencyCall,
            ratv::ReturnKeyType::Continue => Self::Continue,
            ratv::ReturnKeyType::Default | ratv::ReturnKeyType::Unknown(_) => Self::Default,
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

impl From<ratv::TextInputSession> for FfiTextInputSession {
    fn from(s: ratv::TextInputSession) -> Self {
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
    pub icon_data: Option<Vec<u8>>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiUserAccount {
    pub account_id: String,
    pub name: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiCompanionNowPlaying {
    pub identifier: Option<String>,
    pub playback_rate: Option<f64>,
    pub playback_state: Option<i64>,
    pub player_identifier: Option<String>,
    pub captions_enabled: Option<bool>,
    pub has_valid_caption_options: Option<bool>,
    pub image_data: Option<Vec<u8>>,
    pub image_data_is_placeholder: bool,
    pub title: Option<String>,
    pub episode_title: Option<String>,
    pub genre: Option<String>,
    pub duration: Option<f64>,
    pub season_number: Option<u64>,
    pub episode_number: Option<u64>,
    pub rating_description: Option<String>,
    pub extended_description: Option<String>,
    pub bundle_id: Option<String>,
    pub canonical_id: Option<String>,
    pub is_apple_original: bool,
    pub image_url_template: Option<String>,
}

impl From<ratv::CompanionNowPlaying> for FfiCompanionNowPlaying {
    fn from(np: ratv::CompanionNowPlaying) -> Self {
        Self {
            identifier: np.identifier,
            playback_rate: np.playback_rate,
            playback_state: np.playback_state,
            player_identifier: np.player_identifier,
            captions_enabled: np.captions_enabled,
            has_valid_caption_options: np.has_valid_caption_options,
            image_data: np.image_data,
            image_data_is_placeholder: np.image_data_is_placeholder,
            title: np.title,
            episode_title: np.episode_title,
            genre: np.genre,
            duration: np.duration,
            season_number: np.season_number,
            episode_number: np.episode_number,
            rating_description: np.rating_description,
            extended_description: np.extended_description,
            bundle_id: np.bundle_id,
            canonical_id: np.canonical_id,
            is_apple_original: np.is_apple_original,
            image_url_template: np.image_url_template,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiUpNextItem {
    pub identifier: String,
    pub title: String,
    pub show_title: Option<String>,
    pub kind: String,
    pub play_kind_code: u64,
    pub genre: Option<String>,
    pub season_number: Option<u64>,
    pub episode_number: Option<u64>,
    pub duration: Option<f64>,
    pub rating_description: Option<String>,
    pub description: Option<String>,
    pub reason: Option<String>,
    pub service: Option<String>,
    pub is_apple_original: bool,
    pub image_url_template: Option<String>,
    pub product_url: Option<String>,
    pub show_url: Option<String>,
    pub show_identifier: Option<String>,
}

impl From<ratv::UpNextItem> for FfiUpNextItem {
    fn from(item: ratv::UpNextItem) -> Self {
        let play_kind_code = item.play_kind_code();
        Self {
            identifier: item.identifier,
            title: item.title,
            show_title: item.show_title,
            kind: item.kind,
            play_kind_code,
            genre: item.genre,
            season_number: item.season_number,
            episode_number: item.episode_number,
            duration: item.duration,
            rating_description: item.rating_description,
            description: item.description,
            reason: item.reason,
            service: item.service,
            is_apple_original: item.is_apple_original,
            image_url_template: item.image_url_template,
            product_url: item.product_url,
            show_url: item.show_url,
            show_identifier: item.show_identifier,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiUpNextPage {
    pub items: Vec<FfiUpNextItem>,
    pub pagination_token: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiSiriRemoteInfo {
    pub name: Option<String>,
    pub tv_name: Option<String>,
    pub tv_model: Option<String>,
    pub identifier: Option<String>,
    pub serial_number: Option<String>,
    pub firmware_version: Option<String>,
    pub supports_find_my: bool,
    pub connected: bool,
}

impl From<ratv::SiriRemoteInfo> for FfiSiriRemoteInfo {
    fn from(info: ratv::SiriRemoteInfo) -> Self {
        Self {
            name: info.name,
            tv_name: info.tv_name,
            tv_model: info.tv_model,
            identifier: info.identifier,
            serial_number: info.serial_number,
            firmware_version: info.firmware_version,
            supports_find_my: info.supports_find_my,
            connected: info.connected,
        }
    }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiCompanionEvent {
    PowerState { state: FfiPowerState },
    MediaControlFlags { flags: u64 },
    TextInputStarted { session: FfiTextInputSession },
    TextInputUpdated { session: FfiTextInputSession },
    TextInputStopped,
    SiriEndpoint,
    NowPlayingUpdated { info: FfiCompanionNowPlaying },
    SupportedActions { guide_supported: bool },
    SiriRemoteInfoUpdated { info: FfiSiriRemoteInfo },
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
    np: &ratv::NowPlaying,
    art: Option<&ratv::Artwork>,
    vol: &ratv::MrpVolumeState,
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
    inner: Mutex<Option<ratv::CompanionPairing>>,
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
    inner: Mutex<Option<ratv::AirPlayPairing>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiAirPlayPairing {
    pub async fn finish(&self, pin: String, display_name: String) -> Result<String, AtvError> {
        let _ = display_name;
        let pairing = self
            .inner
            .lock()
            .await
            .take()
            .ok_or_else(|| AtvError::Protocol {
                detail: "AirPlay pairing session already completed or cancelled".into(),
            })?;
        let creds = pairing.finish(&pin).await?;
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
    let pairing = ratv::CompanionPairing::start(&host, port).await?;
    Ok(Arc::new(FfiCompanionPairing {
        inner: Mutex::new(Some(pairing)),
    }))
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn start_airplay_pairing(
    host: String,
    port: u16,
) -> Result<Arc<FfiAirPlayPairing>, AtvError> {
    let pairing = ratv::AirPlayPairing::start(&host, port).await?;
    Ok(Arc::new(FfiAirPlayPairing {
        inner: Mutex::new(Some(pairing)),
    }))
}

// ---------------------------------------------------------------------------
// Live Companion Link Client
// ---------------------------------------------------------------------------

#[derive(uniffi::Object)]
pub struct FfiCompanionClient {
    client: ratv::CompanionClient,
    events: Mutex<broadcast::Receiver<ratv::CompanionEvent>>,
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn connect_companion(
    host: String,
    port: u16,
    credentials: String,
    client_name: String,
) -> Result<Arc<FfiCompanionClient>, AtvError> {
    let creds = ratv::HapCredentials::parse(&credentials)?;
    let client = ratv::CompanionClient::connect(&host, port, &creds, &client_name).await?;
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
                Ok(ratv::CompanionEvent::PowerState(state)) => {
                    return Some(FfiCompanionEvent::PowerState {
                        state: state.into(),
                    });
                }
                Ok(ratv::CompanionEvent::MediaControlFlags(flags)) => {
                    return Some(FfiCompanionEvent::MediaControlFlags {
                        flags: flags.bits(),
                    });
                }
                Ok(ratv::CompanionEvent::TextInputStarted(session)) => {
                    return Some(FfiCompanionEvent::TextInputStarted {
                        session: session.into(),
                    });
                }
                Ok(ratv::CompanionEvent::TextInputUpdated(session)) => {
                    return Some(FfiCompanionEvent::TextInputUpdated {
                        session: session.into(),
                    });
                }
                Ok(ratv::CompanionEvent::TextInputStopped) => {
                    return Some(FfiCompanionEvent::TextInputStopped);
                }
                Ok(ratv::CompanionEvent::SiriEndpoint) => {
                    return Some(FfiCompanionEvent::SiriEndpoint);
                }
                Ok(ratv::CompanionEvent::NowPlayingUpdated(info)) => {
                    return Some(FfiCompanionEvent::NowPlayingUpdated { info: info.into() });
                }
                Ok(ratv::CompanionEvent::SupportedActions(actions)) => {
                    return Some(FfiCompanionEvent::SupportedActions {
                        guide_supported: actions.guide_supported,
                    });
                }
                Ok(ratv::CompanionEvent::SiriRemoteInfoUpdated(info)) => {
                    return Some(FfiCompanionEvent::SiriRemoteInfoUpdated { info: info.into() });
                }
                Ok(ratv::CompanionEvent::Disconnected(reason)) => {
                    return Some(FfiCompanionEvent::Disconnected { reason });
                }
                Ok(ratv::CompanionEvent::Event { .. }) => continue,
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
                icon_data: a.icon_data,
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

    pub async fn toggle_reduce_loud_sounds(&self, enabled: bool) -> Result<(), AtvError> {
        self.client.toggle_reduce_loud_sounds(enabled).await?;
        Ok(())
    }

    pub async fn toggle_system_appearance(&self, light: bool) -> Result<(), AtvError> {
        self.client.toggle_system_appearance(light).await?;
        Ok(())
    }

    pub async fn fetch_now_playing_info(&self) -> Result<Option<FfiCompanionNowPlaying>, AtvError> {
        Ok(self.client.fetch_now_playing_info().await?.map(Into::into))
    }

    pub async fn fetch_supported_actions(&self) -> Result<bool, AtvError> {
        Ok(self.client.fetch_supported_actions().await?.guide_supported)
    }

    pub async fn fetch_up_next(
        &self,
        pagination_token: Option<String>,
    ) -> Result<FfiUpNextPage, AtvError> {
        let page = self
            .client
            .fetch_up_next(pagination_token.as_deref())
            .await?;
        Ok(FfiUpNextPage {
            items: page.items.into_iter().map(Into::into).collect(),
            pagination_token: page.pagination_token,
        })
    }

    pub async fn play_media(
        &self,
        identifier: Option<String>,
        kind: Option<u64>,
        url: Option<String>,
    ) -> Result<(), AtvError> {
        self.client
            .play_media(identifier.as_deref(), kind, url.as_deref())
            .await?;
        Ok(())
    }

    pub async fn mark_as_watched(&self, media_identifier: String) -> Result<(), AtvError> {
        self.client.mark_as_watched(&media_identifier).await?;
        Ok(())
    }

    pub async fn add_to_up_next(&self, media_identifier: String) -> Result<(), AtvError> {
        self.client.add_to_up_next(&media_identifier).await?;
        Ok(())
    }

    pub async fn remove_from_up_next(&self, media_identifier: String) -> Result<(), AtvError> {
        self.client.remove_from_up_next(&media_identifier).await?;
        Ok(())
    }

    pub async fn fetch_siri_remote_info(&self) -> Result<Option<FfiSiriRemoteInfo>, AtvError> {
        Ok(self.client.fetch_siri_remote_info().await?.map(Into::into))
    }

    pub async fn toggle_finding_mode(&self, enabled: bool) -> Result<(), AtvError> {
        self.client.toggle_finding_mode(enabled).await?;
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
    now_playing: watch::Receiver<ratv::NowPlaying>,
    artwork: watch::Receiver<Option<ratv::Artwork>>,
    volume: watch::Receiver<ratv::MrpVolumeState>,
    emitted_initial: bool,
    last_artwork_request_id: Option<String>,
}

#[derive(uniffi::Object)]
pub struct FfiAirPlayClient {
    client: ratv::AirPlayMrpClient,
    watches: Mutex<AirPlayWatches>,
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn connect_airplay(
    host: String,
    port: u16,
    credentials: String,
    client_name: String,
) -> Result<Arc<FfiAirPlayClient>, AtvError> {
    let creds = ratv::HapCredentials::parse(&credentials)?;
    let client = ratv::AirPlayMrpClient::connect(&host, port, &creds, &client_name).await?;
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
        self.client.send_command(ratv::MrpCommand::Play).await?;
        Ok(())
    }

    pub async fn pause(&self) -> Result<(), AtvError> {
        self.client.send_command(ratv::MrpCommand::Pause).await?;
        Ok(())
    }

    pub async fn toggle_play_pause(&self) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::TogglePlayPause)
            .await?;
        Ok(())
    }

    pub async fn stop(&self) -> Result<(), AtvError> {
        self.client.send_command(ratv::MrpCommand::Stop).await?;
        Ok(())
    }

    pub async fn next_track(&self) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::NextTrack)
            .await?;
        Ok(())
    }

    pub async fn previous_track(&self) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::PreviousTrack)
            .await?;
        Ok(())
    }

    pub async fn skip_forward(&self, seconds: f32) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::SkipForward(seconds))
            .await?;
        Ok(())
    }

    pub async fn skip_backward(&self, seconds: f32) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::SkipBackward(seconds))
            .await?;
        Ok(())
    }

    pub async fn seek_to(&self, seconds: f64) -> Result<(), AtvError> {
        self.client
            .send_command(ratv::MrpCommand::SeekToPosition(seconds))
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
        let btn: ratv::RemoteButton = FfiRemoteButton::PlayPause.into();
        assert_eq!(btn, ratv::RemoteButton::PlayPause);
    }

    #[test]
    fn classifies_errors_by_user_action() {
        use ratv::companion::Error as C;
        use std::io::{Error as IoError, ErrorKind};

        let timeout: AtvError = C::Timeout("connecting to Companion at 10.0.0.1:1".into()).into();
        assert!(matches!(timeout, AtvError::Timeout { .. }));

        let refused: AtvError = C::Io(IoError::from(ErrorKind::ConnectionRefused)).into();
        assert!(matches!(refused, AtvError::Unreachable { .. }));

        let closed: AtvError = C::Closed("reset".into()).into();
        assert!(matches!(closed, AtvError::ConnectionLost { .. }));

        let wrong_pin: AtvError = C::Hap(ratv::hap::Error::HapStatus {
            code: 0x02,
            label: "Authentication",
        })
        .into();
        assert!(matches!(wrong_pin, AtvError::AuthenticationFailed { .. }));

        let backoff: AtvError = ratv::hap::Error::HapStatus {
            code: 0x03,
            label: "BackOff",
        }
        .into();
        assert!(matches!(backoff, AtvError::Busy { .. }));

        let airplay_auth: AtvError = ratv::airplay::Error::HttpStatus {
            method: "POST".into(),
            uri: "/pair-verify".into(),
            status: 470,
        }
        .into();
        assert!(matches!(
            airplay_auth,
            AtvError::AuthenticationFailed { .. }
        ));

        let protocol: AtvError = C::Protocol("unexpected frame".into()).into();
        assert!(matches!(protocol, AtvError::Protocol { .. }));
    }
}
