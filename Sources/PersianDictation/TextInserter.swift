import AppKit
import ApplicationServices

/// Inserts text into whatever app currently has keyboard focus by pasting it
/// (clipboard + synthetic ⌘V), then restoring the user's clipboard.
///
/// Pasting is used instead of synthesized typing because it is reliable for
/// Persian text (ZWNJ, combining marks) in every kind of app, including Electron ones.
enum TextInserter {
    /// Synthetic key events require the Accessibility permission.
    static func isTrusted(prompt: Bool) -> Bool {
        let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: prompt] as CFDictionary
        return AXIsProcessTrustedWithOptions(options)
    }

    /// The user's clipboard, saved before our first paste and not yet restored. Kept across
    /// back-to-back pastes so a quick second paste doesn't save our own text as "the user's".
    private static var saved: [NSPasteboardItem]?
    private static var restore: DispatchWorkItem?
    private static var provider: PasteProvider?

    /// Restore no earlier than this after ⌘V, and this long after the target app last read the text.
    private static let minimumHold: TimeInterval = 1.5
    private static let afterRead: TimeInterval = 1.0
    /// Nobody read it (the paste didn't happen): restore anyway.
    private static let maximumHold: TimeInterval = 5

    /// Whether the target app hasn't read the latest paste yet, and what to do once it has.
    private static var unread = false
    private static var readWaiters: [() -> Void] = []
    /// After the app read the paste, give it this long to insert the text (browsers do it asynchronously).
    private static let insertDelay: TimeInterval = 0.2

    /// A Return press is waiting for the last paste to be read: later pastes wait for the Return,
    /// or they would land before it (e.g. in the chat box before the message is sent).
    private static var returnPending = false
    /// Pastes and Return presses that came while a Return was pending, in order.
    private static var afterReturn: [() -> Void] = []
    /// How long after posting Return before [pressReturnAfterPaste]'s `didPress` runs (the Enter
    /// hotkey is registered again then, and must not catch our own Return).
    private static let returnDelivery: TimeInterval = 0.25

    /// Main thread only.
    static func insert(_ text: String) {
        guard !text.isEmpty else { return }
        if returnPending {
            afterReturn.append { insert(text) }
            return
        }
        let pasteboard = NSPasteboard.general
        restore?.cancel()
        UserPasteWatch.disable()
        if saved == nil { saved = snapshot(pasteboard) }

        // The text is provided lazily, so we learn when the target app actually reads it. Browsers
        // read asynchronously: in Google Calendar Chrome often read it after the old fixed 0.4 s, when
        // the user's clipboard was already back, and nothing was pasted (the Edit menu still flashed).
        let sent = Date()
        var changeCount = 0 // set after writing; captured by reference
        unread = true
        let provider = PasteProvider(text: text) { requestedAt in
            DiagnosticsLog.verbose(String(format: "paste read after %.0f ms", requestedAt.timeIntervalSince(sent) * 1000))
            unread = false
            let waiters = readWaiters
            readWaiters = []
            if !waiters.isEmpty {
                DispatchQueue.main.asyncAfter(deadline: .now() + insertDelay) { waiters.forEach { $0() } }
            }
            scheduleRestore(at: max(sent.addingTimeInterval(minimumHold), requestedAt.addingTimeInterval(afterRead)),
                            changeCount: changeCount)
        }
        self.provider = provider
        pasteboard.clearContents()
        let item = NSPasteboardItem()
        item.setDataProvider(provider, forTypes: [.string])
        // Ask clipboard managers not to record this temporary entry.
        item.setString("", forType: NSPasteboard.PasteboardType("org.nspasteboard.TransientType"))
        pasteboard.writeObjects([item])
        changeCount = pasteboard.changeCount

        sendCommandV()
        scheduleRestore(at: sent.addingTimeInterval(maximumHold), changeCount: changeCount, unread: true)
    }

    private static func scheduleRestore(at time: Date, changeCount: Int, unread: Bool = false) {
        restore?.cancel()
        restoreChangeCount = changeCount
        let work = DispatchWorkItem { restoreClipboard(changeCount: changeCount, unread: unread) }
        restore = work
        // The app has read the paste: from now on the user's own ⌘V means they want their clipboard.
        if !unread { UserPasteWatch.enable() }
        DispatchQueue.main.asyncAfter(deadline: .now() + max(0, time.timeIntervalSinceNow), execute: work)
    }

    private static var restoreChangeCount = 0

    /// The user pressed ⌘V themselves while our text was still on the clipboard and the target app
    /// had already read our paste. They copied something before dictating and want that pasted, not
    /// the dictated text a second time (the user's report: Enter, then ⌘V at once pasted the dictation
    /// again, because the clipboard came back only 1.5 s after our paste). Runs inside the event tap,
    /// before the key reaches the app, so the app reads the restored clipboard.
    fileprivate static func userPressedPaste() {
        guard let work = restore, !unread, saved != nil else { return }
        work.cancel()
        DiagnosticsLog.write("user pressed ⌘V; restoring the clipboard now")
        restoreClipboard(changeCount: restoreChangeCount, unread: false)
    }

    private static func restoreClipboard(changeCount: Int, unread: Bool) {
        UserPasteWatch.disable()
        restore = nil
        provider = nil
        let pasteboard = NSPasteboard.general
        defer { saved = nil }
        if unread {
            DiagnosticsLog.verbose("paste never read; restoring the clipboard")
            // The paste didn't happen, so don't press Enter: it would send the message without it.
            if !readWaiters.isEmpty { DiagnosticsLog.write("paste never read; not pressing Enter") }
            readWaiters = []
            Self.unread = false
            if returnPending { DispatchQueue.main.async { returnDone() } }
        }
        // Don't clobber something the user copied in the meantime.
        guard pasteboard.changeCount == changeCount, let saved else { return }
        pasteboard.clearContents()
        if !saved.isEmpty { pasteboard.writeObjects(saved) }
    }

    private static func snapshot(_ pasteboard: NSPasteboard) -> [NSPasteboardItem] {
        (pasteboard.pasteboardItems ?? []).map { original in
            let copy = NSPasteboardItem()
            for type in original.types {
                if let data = original.data(forType: type) {
                    copy.setData(data, forType: type)
                }
            }
            return copy
        }
    }

    /// Press Return in the focused app once it has inserted the last paste. Main thread only.
    /// `willPress` runs right before the key is posted, `didPress` a moment after it was delivered
    /// (also when it isn't pressed because the paste was never read).
    static func pressReturnAfterPaste(willPress: (() -> Void)? = nil, didPress: (() -> Void)? = nil) {
        if returnPending {
            afterReturn.append { pressReturnAfterPaste(willPress: willPress, didPress: didPress) }
            return
        }
        returnPending = true
        returnDidPress = didPress
        let press = {
            willPress?()
            DiagnosticsLog.write("pressing Enter after the last paste")
            sendKey(36) // kVK_Return
            DispatchQueue.main.asyncAfter(deadline: .now() + returnDelivery) { returnDone() }
        }
        if unread {
            readWaiters.append(press)
        } else {
            DispatchQueue.main.asyncAfter(deadline: .now() + insertDelay, execute: press)
        }
    }

    private static var returnDidPress: (() -> Void)?

    /// The Return was delivered (or dropped): paste what waited for it.
    private static func returnDone() {
        guard returnPending else { return }
        returnPending = false
        let done = returnDidPress
        returnDidPress = nil
        done?()
        // Stops at the next Return, which queues the rest again until it is through.
        while !returnPending && !afterReturn.isEmpty { afterReturn.removeFirst()() }
    }

    private static func sendCommandV() {
        sendKey(9, flags: .maskCommand) // kVK_ANSI_V
    }

    private static func sendKey(_ key: CGKeyCode, flags: CGEventFlags = []) {
        let source = CGEventSource(stateID: .combinedSessionState)
        let down = CGEvent(keyboardEventSource: source, virtualKey: key, keyDown: true)
        let up = CGEvent(keyboardEventSource: source, virtualKey: key, keyDown: false)
        down?.flags = flags
        up?.flags = flags
        // Marked, so the ⌘V watch can tell our own keys from the user's.
        down?.setIntegerValueField(.eventSourceUserData, value: UserPasteWatch.marker)
        up?.setIntegerValueField(.eventSourceUserData, value: UserPasteWatch.marker)
        down?.post(tap: .cghidEventTap)
        up?.post(tap: .cghidEventTap)
    }
}

/// Supplies the pasted text when an app asks for it, and reports when that happened.
private final class PasteProvider: NSObject, NSPasteboardItemDataProvider {
    private let text: String
    private let onRead: (Date) -> Void

    init(text: String, onRead: @escaping (Date) -> Void) {
        self.text = text
        self.onRead = onRead
    }

    func pasteboard(_ pasteboard: NSPasteboard?, item: NSPasteboardItem, provideDataForType type: NSPasteboard.PasteboardType) {
        item.setString(text, forType: type)
        let now = Date()
        DispatchQueue.main.async { self.onRead(now) }
    }
}

/// Watches for the user's own ⌘V while a clipboard restore is pending ([TextInserter.userPressedPaste]).
/// An active event tap on the main run loop, enabled only during that window (≤ 5 s after a paste), so
/// the rest of the time no key passes through us. Needs the Accessibility permission, which pasting
/// needs anyway; without it the clipboard is simply restored on the timer as before.
enum UserPasteWatch {
    /// `eventSourceUserData` of the keys we post ourselves ('PDCT').
    static let marker: Int64 = 0x5044_4354

    private static var tap: CFMachPort?
    private static var wanted = false
    private static var loggedFailure = false

    /// Creates the (disabled) tap; called at launch so the log says whether it works.
    static func prepare() {
        guard tap == nil, TextInserter.isTrusted(prompt: false) else { return }
        let mask = CGEventMask(1 << CGEventType.keyDown.rawValue)
        guard let port = CGEvent.tapCreate(tap: .cgSessionEventTap, place: .headInsertEventTap,
                                           options: .defaultTap, eventsOfInterest: mask,
                                           callback: { _, type, event, _ in
            UserPasteWatch.handle(type, event)
            return Unmanaged.passUnretained(event)
        }, userInfo: nil) else {
            if !loggedFailure { DiagnosticsLog.write("⌘V watch unavailable (event tap refused)") }
            loggedFailure = true
            return
        }
        CGEvent.tapEnable(tap: port, enable: false)
        let source = CFMachPortCreateRunLoopSource(nil, port, 0)
        CFRunLoopAddSource(CFRunLoopGetMain(), source, .commonModes)
        tap = port
        DiagnosticsLog.write("⌘V watch ready")
    }

    static func enable() {
        wanted = true
        prepare()
        if let tap { CGEvent.tapEnable(tap: tap, enable: true) }
    }

    static func disable() {
        wanted = false
        if let tap { CGEvent.tapEnable(tap: tap, enable: false) }
    }

    private static func handle(_ type: CGEventType, _ event: CGEvent) {
        switch type {
        case .tapDisabledByTimeout:
            if wanted, let tap { CGEvent.tapEnable(tap: tap, enable: true) }
        case .keyDown:
            guard wanted, event.flags.contains(.maskCommand), !event.flags.contains(.maskControl),
                  event.getIntegerValueField(.eventSourceUserData) != marker, isV(event) else { return }
            TextInserter.userPressedPaste()
        default:
            break
        }
    }

    /// V on QWERTY-based layouts (Persian included) is key code 9; other Latin layouts by character.
    private static func isV(_ event: CGEvent) -> Bool {
        if event.getIntegerValueField(.keyboardEventKeycode) == 9 { return true }
        var length = 0
        var chars = [UniChar](repeating: 0, count: 4)
        event.keyboardGetUnicodeString(maxStringLength: 4, actualStringLength: &length, unicodeString: &chars)
        return length == 1 && (chars[0] == 0x76 || chars[0] == 0x56)
    }
}
