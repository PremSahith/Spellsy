import AppKit
import SwiftUI

/// A popup that takes keystrokes (1–3, Return, Esc) without pulling focus from the app being edited.
final class KeyPanel: NSPanel {
    var onKey: (NSEvent) -> Bool = { _ in false }
    override var canBecomeKey: Bool { true }

    override func sendEvent(_ event: NSEvent) {
        if event.type == .keyDown, onKey(event) { return }
        super.sendEvent(event)
    }
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, NSWindowDelegate, NSMenuDelegate {
    private var statusItem: NSStatusItem!
    private var panel: KeyPanel?
    private var model: PopupModel?
    private var task: Task<Void, Never>?
    private var clickMonitor: Any?
    private var home: NSWindow?
    private var panelTop = NSPoint.zero
    private let voice = Voice()
    private var loginItem: NSMenuItem!

    func applicationDidFinishLaunching(_ note: Notification) {
        Fonts.register()
        NSApp.mainMenu = Self.editMenu()
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        statusItem.button?.image = NSImage(systemSymbolName: "sparkles", accessibilityDescription: "Spellsy")
        let menu = NSMenu()
        menu.addItem(item("Fix selected text   \(HotKey.label)", #selector(trigger)))
        menu.addItem(.separator())
        menu.addItem(item("Open Spellsy…", #selector(openSettings), key: ","))
        loginItem = item("Open at Login", #selector(toggleLogin))
        menu.addItem(loginItem)
        menu.addItem(NSMenuItem(title: "Quit Spellsy", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q"))
        menu.delegate = self
        statusItem.menu = menu
        setUpLogin()

        if !HotKey.register({ MainActor.assumeIsolated { self.trigger() } }) {
            NSLog("Spellsy: \(HotKey.label) is taken by another app")
        }
        if !AXIsProcessTrusted() || (Store.geminiKey.isEmpty && Store.groqKey.isEmpty) { openSettings() }
    }

    /// Menu-bar apps have no menu bar of their own, and without an Edit menu ⌘V, ⌘C, ⌘X, ⌘A and ⌘Z
    /// do nothing in text fields. This one is never shown; it only gives those shortcuts a home.
    private static func editMenu() -> NSMenu {
        let edit = NSMenu(title: "Edit")
        edit.addItem(withTitle: "Undo", action: Selector(("undo:")), keyEquivalent: "z")
        edit.addItem(withTitle: "Redo", action: Selector(("redo:")), keyEquivalent: "Z")
        edit.addItem(.separator())
        edit.addItem(withTitle: "Cut", action: #selector(NSText.cut(_:)), keyEquivalent: "x")
        edit.addItem(withTitle: "Copy", action: #selector(NSText.copy(_:)), keyEquivalent: "c")
        edit.addItem(withTitle: "Paste", action: #selector(NSText.paste(_:)), keyEquivalent: "v")
        edit.addItem(withTitle: "Select All", action: #selector(NSText.selectAll(_:)), keyEquivalent: "a")
        let app = NSMenu(title: "Spellsy")
        app.addItem(withTitle: "Close Window", action: #selector(NSWindow.performClose(_:)), keyEquivalent: "w")
        app.addItem(withTitle: "Quit Spellsy", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        let bar = NSMenu()
        for menu in [app, edit] {
            let item = NSMenuItem()
            item.submenu = menu
            bar.addItem(item)
        }
        return bar
    }

    /// Opening Spellsy again (Spotlight, Launchpad, Finder) shows its window: the menu-bar icon
    /// alone is easy to miss, and on notched MacBooks a full menu bar hides it entirely.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows: Bool) -> Bool {
        openSettings()
        return false
    }

    /// Start at login by default, once, when running the installed copy in /Applications.
    private func setUpLogin() {
        if LoginItem.available, !UserDefaults.standard.bool(forKey: "login_set") {
            UserDefaults.standard.set(true, forKey: "login_set")
            LoginItem.set(true)
        }
    }

    @objc private func toggleLogin() { LoginItem.set(!LoginItem.isOn) }

    /// The checkmark can change from the window or System Settings, so read it fresh each time.
    func menuWillOpen(_ menu: NSMenu) {
        loginItem.isEnabled = LoginItem.available
        loginItem.state = LoginItem.isOn ? .on : .off
    }

    private func item(_ title: String, _ action: Selector, key: String = "") -> NSMenuItem {
        let i = NSMenuItem(title: title, action: action, keyEquivalent: key)
        i.target = self
        return i
    }

    @objc func trigger() {
        task?.cancel()
        close()
        task = Task {
            guard AXIsProcessTrusted() else {
                // Shows macOS's own "allow Accessibility" prompt with a button to the right settings page.
                AXIsProcessTrustedWithOptions(["AXTrustedCheckOptionPrompt": true] as CFDictionary)
                show("", failure: "Spellsy needs Accessibility access to copy and paste. Turn Spellsy on in System Settings → Privacy & Security → Accessibility.")
                return
            }
            // Nothing selected: listen instead, and type the result where the cursor is.
            guard let text = await Clipboard.copySelection() else {
                show("")
                listen()
                return
            }
            show(text)
            await request()
        }
    }

    private func listen() {
        guard let m = model else { return }
        m.phase = .listening("")
        Task {
            guard await Voice.authorize() else {
                m.phase = .failed("Spellsy needs Microphone and Speech Recognition access. Turn both on in System Settings → Privacy & Security.")
                return
            }
            guard model === m else { return }
            do {
                try voice.start(partial: { m.phase = .listening($0) }) { heard in
                    guard self.model === m else { return }
                    guard let heard else {
                        m.phase = .failed("Didn't catch that. Click the mic to try again.")
                        return
                    }
                    m.original = heard
                    self.task = Task { await self.request() }
                }
            } catch {
                m.phase = .failed(Self.message(for: error))
            }
        }
    }

    private func request() async {
        guard let m = model else { return }
        m.phase = .loading
        do {
            let r = try await AI.rewrite(m.original, tone: m.tone, geminiKey: Store.geminiKey,
                                         groqKey: Store.groqKey, picks: Store.picks)
            if model === m {
                m.showAll = false
                m.phase = .ready(r.options, r.by)
            }
        } catch {
            if Task.isCancelled || model !== m { return }
            m.phase = .failed(Self.message(for: error))
        }
    }

    static func message(for error: Error) -> String {
        if let e = error as? URLError, [.notConnectedToInternet, .networkConnectionLost, .cannotFindHost].contains(e.code) {
            return "No internet. Check your connection and try again."
        }
        return error.localizedDescription
    }

    private func show(_ original: String, failure: String? = nil) {
        let m = PopupModel(original: original)
        if let failure { m.phase = .failed(failure) }
        m.onUse = { [weak self] text in self?.use(text) }
        m.onTone = { [weak self] tone in
            guard let self else { return }
            self.model?.tone = tone
            self.task?.cancel()
            self.task = Task { await self.request() }
        }
        m.onMic = { [weak self] in self?.listen() }
        m.onRetry = { [weak self] in
            guard let self else { return }
            self.task = Task { await self.request() }
        }
        model = m

        let p = KeyPanel(contentRect: NSRect(x: 0, y: 0, width: 440, height: 160),
                         styleMask: [.nonactivatingPanel, .borderless], backing: .buffered, defer: false)
        p.isFloatingPanel = true
        p.level = .floating
        p.backgroundColor = .clear
        p.isOpaque = false
        p.hasShadow = true
        p.hidesOnDeactivate = false
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        let host = NSHostingController(rootView: PopupView(m: m))
        host.sizingOptions = [.preferredContentSize]
        p.contentViewController = host
        p.delegate = self
        p.onKey = { [weak self] e in self?.handleKey(e) ?? false }

        // Open just below the mouse pointer, kept on screen.
        let mouse = NSEvent.mouseLocation
        let screen = NSScreen.screens.first { $0.frame.contains(mouse) } ?? NSScreen.main!
        let vf = screen.visibleFrame
        panelTop = NSPoint(x: min(max(mouse.x - 30, vf.minX + 8), vf.maxX - 448), y: min(mouse.y - 16, vf.maxY - 8))
        place(p)
        p.makeKeyAndOrderFront(nil)
        panel = p

        clickMonitor = NSEvent.addGlobalMonitorForEvents(matching: [.leftMouseDown, .rightMouseDown]) { [weak self] _ in
            MainActor.assumeIsolated { self?.dismiss() }
        }
    }

    /// Keep the top edge fixed as the content grows, but never run off the bottom of the screen.
    private func place(_ p: NSWindow) {
        var top = panelTop
        if let vf = p.screen?.visibleFrame ?? NSScreen.main?.visibleFrame, top.y - p.frame.height < vf.minY + 8 {
            top.y = vf.minY + 8 + p.frame.height
        }
        p.setFrameTopLeftPoint(top)
    }

    func windowDidResize(_ note: Notification) {
        if let p = note.object as? NSWindow, p === panel { place(p) }
    }

    private func handleKey(_ e: NSEvent) -> Bool {
        if e.keyCode == 53 { dismiss(); return true }  // Esc
        if model?.isListening == true, e.keyCode == 36 { voice.complete(); return true }  // Return: done speaking
        guard let m = model, !m.options.isEmpty else { return false }
        let options = m.options
        if e.keyCode == 48 { m.showAll.toggle(); return true }  // Tab: show or hide the other versions
        // 1 always works; 2 and 3 only once they're on screen.
        if let n = Int(e.charactersIgnoringModifiers ?? ""), n >= 1, n <= (m.showAll ? options.count : 1) { use(options[n - 1]); return true }
        if e.keyCode == 36 { use(options[0]); return true }  // Return picks the first version
        return false
    }

    private func use(_ text: String) {
        Store.rememberPick(text)
        close()
        // Let focus settle back on the app being edited before pasting into it.
        Task {
            try? await Task.sleep(for: .milliseconds(80))
            await Clipboard.paste(text)
        }
    }

    private func dismiss() {
        task?.cancel()
        close()
    }

    private func close() {
        voice.stop()
        if let mon = clickMonitor { NSEvent.removeMonitor(mon) }
        clickMonitor = nil
        panel?.orderOut(nil)
        panel = nil
        model = nil
    }

    @objc func openSettings() {
        if home == nil {
            let host = NSHostingController(rootView: HomeView(m: HomeModel()))
            host.sizingOptions = []  // the page scrolls, so the window keeps its own size
            let w = NSWindow(contentViewController: host)
            w.title = "Spellsy"
            w.styleMask = [.titled, .closable, .miniaturizable, .resizable]
            w.setContentSize(NSSize(width: 640, height: 800))
            w.contentMinSize = NSSize(width: 560, height: 480)
            w.appearance = NSAppearance(named: .aqua)  // the sketchbook page is always paper-white
            w.isReleasedWhenClosed = false
            w.center()
            home = w
        }
        NSApp.activate()
        home?.makeKeyAndOrderFront(nil)
    }
}

// `Spellsy --snapshot home|popup out.png` draws a view in a real (off-screen) window, so text fields and
// switches render as they do on screen. Used for layout checks and the README images; needs no permissions.
if let i = CommandLine.arguments.firstIndex(of: "--snapshot"), i + 2 < CommandLine.arguments.count {
    MainActor.assumeIsolated {
        Fonts.register()
        NSApplication.shared.appearance = NSAppearance(named: .aqua)
        let view: AnyView
        if CommandLine.arguments[i + 1] == "popup" {
            let m = PopupModel(original: "i will reach late by 10 min sorry traffic is to much")
            m.phase = .ready(["Sorry, I'll be about 10 minutes late. The traffic is really bad.",
                              "I'll be 10 minutes late, sorry! Traffic is heavy.",
                              "Apologies, I'm running 10 minutes late due to heavy traffic."], "gemini")
            m.showAll = CommandLine.arguments.contains("--all")
            view = AnyView(PopupView(m: m).padding(24).background(Color(white: 0.93)))
        } else {
            view = AnyView(HomeContent(m: HomeModel()).frame(width: 640).background(GridPaper()))
        }
        let host = NSHostingView(rootView: view)
        host.frame.size = host.fittingSize
        let window = NSWindow(contentRect: host.frame, styleMask: .borderless, backing: .buffered, defer: false)
        window.contentView = host
        host.layoutSubtreeIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))  // let SwiftUI finish its first pass
        if let rep = host.bitmapImageRepForCachingDisplay(in: host.bounds) {
            host.cacheDisplay(in: host.bounds, to: rep)
            try? rep.representation(using: .png, properties: [:])?.write(to: URL(fileURLWithPath: CommandLine.arguments[i + 2]))
        }
    }
    exit(0)
}

// `Spellsy --fix "text" [--groq]` prints 3 versions: a quick check of the AI path without the UI.
if let i = CommandLine.arguments.firstIndex(of: "--fix"), i + 1 < CommandLine.arguments.count {
    let text = CommandLine.arguments[i + 1]
    let groqOnly = CommandLine.arguments.contains("--groq")
    let done = DispatchSemaphore(value: 0)
    Task.detached {
        do {
            let r = try await AI.rewrite(text, tone: nil, geminiKey: groqOnly ? "" : Store.geminiKey,
                                         groqKey: Store.groqKey, picks: [])
            print("via \(r.by)")
            r.options.forEach { print("- \($0)") }
        } catch {
            print("error: \(error.localizedDescription)")
        }
        done.signal()
    }
    done.wait()
    exit(0)
}

// Top-level code runs on the main thread; tell the compiler so it can build the main-actor delegate.
MainActor.assumeIsolated {
    let delegate = AppDelegate()
    NSApplication.shared.delegate = delegate
    NSApplication.shared.run()
}
