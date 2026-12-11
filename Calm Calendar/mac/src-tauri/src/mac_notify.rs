//! macOS reminder notifications that report clicks, through Apple's
//! `UNUserNotificationCenter` (objc2 bindings).
//!
//! Why not only `tauri-plugin-notification`: on macOS it posts through the
//! deprecated `NSUserNotificationCenter` (via `notify-rust` /
//! `mac-notification-sys`). Run unbundled it posts as Terminal and never gets
//! the delivery confirmation, so it stops waiting after 2 s and a click is
//! never reported; inside the `.app` its click reporting depends on the same
//! deprecated API. `UNUserNotificationCenter` is the supported API and calls
//! our delegate when a notification is clicked, also later from
//! Notification Center, as long as the app runs.
//!
//! `UNUserNotificationCenter` only works inside an app bundle (it throws in a
//! bare executable), so [`init`] returns false when the process is not a
//! `.app`; the caller then falls back to the plugin, whose notifications
//! show but do not open anything when clicked. In practice: clicks are
//! meant to work in `npm run tauri build -- --debug` (and release) builds,
//! not in `npm run tauri dev`. The menu-bar lines work in both. If macOS
//! refuses permission (`UNErrorDomain` 1, seen when the .app's binary is
//! started directly instead of through Finder/`open`), [`post`] falls back
//! to the plugin as well.
//!
//! Each notification's request identifier carries its occurrence (see
//! [`crate::tray::item_id`]), so a click needs no lookup table.

use std::sync::OnceLock;

use block2::RcBlock;
use objc2::rc::Retained;
use objc2::runtime::{Bool, NSObject, NSObjectProtocol, ProtocolObject};
use objc2::{AllocAnyThread, define_class, msg_send};
use objc2_foundation::{NSBundle, NSError, NSString};
use objc2_user_notifications::{
    UNAuthorizationOptions, UNMutableNotificationContent, UNNotification, UNNotificationDefaultActionIdentifier,
    UNNotificationPresentationOptions, UNNotificationRequest, UNNotificationResponse, UNNotificationSound,
    UNUserNotificationCenter, UNUserNotificationCenterDelegate,
};

/// Called with the request identifier of a clicked notification.
type OnClick = Box<dyn Fn(&str) + Send + Sync>;
static ON_CLICK: OnceLock<OnClick> = OnceLock::new();

define_class!(
    #[unsafe(super(NSObject))]
    #[name = "CalmCalendarNotificationDelegate"]
    struct Delegate;

    unsafe impl NSObjectProtocol for Delegate {}

    unsafe impl UNUserNotificationCenterDelegate for Delegate {
        /// Show reminders as banners even while the app is in front.
        #[unsafe(method(userNotificationCenter:willPresentNotification:withCompletionHandler:))]
        fn will_present(
            &self,
            _center: &UNUserNotificationCenter,
            _notification: &UNNotification,
            handler: &block2::DynBlock<dyn Fn(UNNotificationPresentationOptions)>,
        ) {
            handler.call((UNNotificationPresentationOptions::Banner
                | UNNotificationPresentationOptions::List
                | UNNotificationPresentationOptions::Sound,));
        }

        /// The notification was clicked (or dismissed, with "dismiss" actions on).
        #[unsafe(method(userNotificationCenter:didReceiveNotificationResponse:withCompletionHandler:))]
        fn did_receive(
            &self,
            _center: &UNUserNotificationCenter,
            response: &UNNotificationResponse,
            handler: &block2::DynBlock<dyn Fn()>,
        ) {
            let clicked = response.actionIdentifier().isEqual(Some(unsafe { UNNotificationDefaultActionIdentifier }));
            if clicked {
                let id = response.notification().request().identifier().to_string();
                if let Some(cb) = ON_CLICK.get() {
                    cb(&id);
                }
            }
            handler.call(());
        }
    }
);

impl Delegate {
    fn new() -> Retained<Self> {
        unsafe { msg_send![Self::alloc(), init] }
    }
}

/// True when this process runs from a `.app` bundle.
pub fn is_bundled() -> bool {
    NSBundle::mainBundle().bundlePath().to_string().ends_with(".app")
}

/// Install the delegate that reports clicks to `on_click` (with the request
/// identifier). Returns false (and does nothing) outside an app bundle.
/// Call once, early (in Tauri's `setup`).
pub fn init(on_click: impl Fn(&str) + Send + Sync + 'static) -> bool {
    if !is_bundled() || ON_CLICK.set(Box::new(on_click)).is_err() {
        return false;
    }
    let delegate = Delegate::new();
    let center = UNUserNotificationCenter::currentNotificationCenter();
    center.setDelegate(Some(ProtocolObject::from_ref(&*delegate)));
    // The center holds its delegate weakly: keep ours for the app's lifetime.
    std::mem::forget(delegate);
    true
}

/// Post a notification now. Asks for permission first (macOS prompts only
/// the first time; later calls answer at once with the stored choice).
/// If macOS refuses (no permission, or the app is not registered with it,
/// `UNErrorDomain` 1), `fallback` runs instead, so the reminder still has a
/// chance to show through the notification plugin (without click handling).
pub fn post(identifier: &str, title: &str, body: &str, fallback: impl Fn() + Send + Sync + 'static) {
    let content = UNMutableNotificationContent::new();
    content.setTitle(&NSString::from_str(title));
    content.setBody(&NSString::from_str(body));
    content.setSound(Some(&UNNotificationSound::defaultSound()));
    let request = UNNotificationRequest::requestWithIdentifier_content_trigger(
        &NSString::from_str(identifier),
        &content,
        None,
    );
    let center = UNUserNotificationCenter::currentNotificationCenter();
    let ask = RcBlock::new(move |granted: Bool, err: *mut NSError| {
        if let Some(err) = unsafe { err.as_ref() } {
            eprintln!("reminders: notification permission: {}; using the fallback", err.localizedDescription());
            fallback();
            return;
        }
        if !granted.as_bool() {
            eprintln!("reminders: notifications are turned off for Calm Calendar (System Settings → Notifications)");
            fallback();
            return;
        }
        let done = RcBlock::new(|err: *mut NSError| {
            if let Some(err) = unsafe { err.as_ref() } {
                eprintln!("reminders: could not show a notification: {}", err.localizedDescription());
            }
        });
        UNUserNotificationCenter::currentNotificationCenter()
            .addNotificationRequest_withCompletionHandler(&request, Some(&done));
    });
    center.requestAuthorizationWithOptions_completionHandler(
        UNAuthorizationOptions::Alert | UNAuthorizationOptions::Sound,
        &ask,
    );
}
