pub mod protocol;
pub mod discovery;
pub mod messaging;
pub mod audio;
pub mod storage;
pub mod ui;
pub mod platform;

// Re-export commonly used types
pub use protocol::*;
pub use discovery::{DiscoveryService, PeerInfo};
pub use messaging::{HttpServer, WsServer, MessageHandler};
pub use audio::AudioManager;
pub use storage::ConfigStore;
