import AppKit
import Carbon.HIToolbox

/// Copies the selection and pastes replacements by pressing ⌘C / ⌘V in the front app,
/// putting the user's own clipboard back afterwards. Needs Accessibility permission.
enum Clipboard {
    /// Every item and type on the clipboard, so images and rich text survive our borrowing it.
    private struct Snapshot {
        let items: [[NSPasteboard.PasteboardType: Data]]

        init(_ pb: NSPasteboard) {
            items = (pb.pasteboardItems ?? []).map { item in
                Dictionary(uniqueKeysWithValues: item.types.compactMap { t in item.data(forType: t).map { (t, $0) } })
            }
        }

        func restore(_ pb: NSPasteboard) {
            pb.clearContents()
            pb.writeObjects(items.map { types in
                let item = NSPasteboardItem()
                types.forEach { item.setData($1, forType: $0) }
                return item
            })
        }
    }

    /// The selected text in the front app, or nil if nothing is selected.
    static func copySelection() async -> String? {
        let pb = NSPasteboard.general
        let saved = Snapshot(pb)
        let before = pb.changeCount
        await waitForModifiersUp()
        press(UInt16(kVK_ANSI_C))
        for _ in 0..<20 where pb.changeCount == before {  // apps take a moment to copy; give up after ~0.5s
            try? await Task.sleep(for: .milliseconds(25))
        }
        guard pb.changeCount != before else { return nil }
        let text = pb.string(forType: .string)
        saved.restore(pb)
        return text?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? text : nil
    }

    static func paste(_ text: String) async {
        let pb = NSPasteboard.general
        let saved = Snapshot(pb)
        pb.clearContents()
        pb.setString(text, forType: .string)
        // Tells clipboard-history apps to skip this temporary entry.
        pb.setData(Data(), forType: NSPasteboard.PasteboardType("org.nspasteboard.TransientType"))
        press(UInt16(kVK_ANSI_V))
        try? await Task.sleep(for: .milliseconds(400))
        saved.restore(pb)
    }

    /// The hotkey's ⌃⌥ may still be held; a ⌘C sent now could arrive as ⌃⌥⌘C.
    private static func waitForModifiersUp() async {
        for _ in 0..<40 {
            let held = CGEventSource.flagsState(.combinedSessionState)
                .intersection([.maskControl, .maskAlternate, .maskShift, .maskCommand])
            if held.isEmpty { return }
            try? await Task.sleep(for: .milliseconds(25))
        }
    }

    private static func press(_ key: CGKeyCode) {
        let src = CGEventSource(stateID: .combinedSessionState)
        for down in [true, false] {
            let e = CGEvent(keyboardEventSource: src, virtualKey: key, keyDown: down)
            e?.flags = .maskCommand
            e?.post(tap: .cghidEventTap)
        }
    }
}

/// The global ⌃⌥Space shortcut. Carbon's hotkey API needs no extra permission.
enum HotKey {
    static let label = "⌃⌥Space"
    nonisolated(unsafe) private static var action: (() -> Void)?

    @discardableResult
    static func register(_ onPress: @escaping () -> Void) -> Bool {
        action = onPress
        var spec = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
        InstallEventHandler(GetApplicationEventTarget(), { _, _, _ in HotKey.action?(); return noErr }, 1, &spec, nil, nil)
        var ref: EventHotKeyRef?
        let id = EventHotKeyID(signature: 0x5350_4C59, id: 1)  // "SPLY"
        return RegisterEventHotKey(UInt32(kVK_Space), UInt32(controlKey | optionKey), id,
                                   GetApplicationEventTarget(), 0, &ref) == noErr
    }
}
