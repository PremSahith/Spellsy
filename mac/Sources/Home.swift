import AppKit
import AVFoundation
import Combine
import ServiceManagement
import Speech
import SwiftUI

// The Spellsy window: a hand-drawn sketchbook page, like the Android setup screen and the website.

enum Ink {
    static let ink = Color(hex: 0x25282E)
    static let muted = Color(hex: 0x5F6672)
    static let grid = Color(hex: 0xE3EBF6)
    static let highlight = Color(hex: 0xFFE45C)
    static let red = Color(hex: 0xD7263D)
    static let green = Color(hex: 0x1E8E5A)
    static let accent = Color(hex: 0xC2185B)
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

extension Font {
    /// Caveat, the handwritten face.
    static func hand(_ size: CGFloat, bold: Bool = true) -> Font { .custom(bold ? "CaveatRoman-Bold" : "CaveatRoman-Regular", size: size) }
    /// Newsreader, the serif body face.
    static func serif(_ size: CGFloat) -> Font { .custom("Newsreader16pt-Regular", size: size) }
}

enum Fonts {
    /// The fonts ship inside the app (copied from the Android project by build.sh).
    static func register() {
        for name in ["caveat", "newsreader"] {
            if let url = Bundle.main.url(forResource: name, withExtension: "ttf") {
                CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
            }
        }
    }
}

enum LoginItem {
    static var isOn: Bool { SMAppService.mainApp.status == .enabled }
    /// Only the copy in /Applications registers: a build-folder copy breaks as soon as it's rebuilt.
    static var available: Bool { Bundle.main.bundlePath.hasPrefix("/Applications/") }

    static func set(_ on: Bool) {
        do {
            if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
        } catch {
            NSLog("Spellsy: login item change failed: \(error)")
        }
    }
}

@MainActor
final class HomeModel: ObservableObject {
    enum TryPhase { case idle, listening, loading, ready([String], String), failed(String) }

    @Published var gemini = ""
    @Published var groq = ""
    @Published var editingGemini = Store.geminiKey.isEmpty
    @Published var editingGroq = Store.groqKey.isEmpty
    @Published var geminiNote = ""
    @Published var groqNote = ""
    @Published var trusted = AXIsProcessTrusted()
    @Published var micOK = HomeModel.micAllowed()
    @Published var loginOn = LoginItem.isOn
    @Published var picks = Store.picks.count
    @Published var tryText = ""
    @Published var tryTone: String?
    @Published var tryPhase = TryPhase.idle
    @Published var copied: Int?

    private let voice = Voice()
    private var tick: AnyCancellable?
    private var work: Task<Void, Never>?

    init() {
        // Permissions change in System Settings, outside the app: re-check every second.
        tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
            .sink { [weak self] _ in MainActor.assumeIsolated { self?.refresh() } }
    }

    var isListening: Bool { if case .listening = tryPhase { return true } else { return false } }
    var isLoading: Bool { if case .loading = tryPhase { return true } else { return false } }

    func refresh() {
        trusted = AXIsProcessTrusted()
        micOK = Self.micAllowed()
        loginOn = LoginItem.isOn
        picks = Store.picks.count
    }

    static func micAllowed() -> Bool {
        AVCaptureDevice.authorizationStatus(for: .audio) == .authorized && SFSpeechRecognizer.authorizationStatus() == .authorized
    }

    func openAccessibility() {
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility")!)
    }

    func allowMic() {
        Task {
            if !(await Voice.authorize()) {
                // Asked before and refused: macOS won't ask again, so open the page to turn it on.
                NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone")!)
            }
            refresh()
        }
    }

    func setLogin(_ on: Bool) {
        LoginItem.set(on)
        loginOn = LoginItem.isOn
    }

    func resetStyle() {
        Store.forgetPicks()
        picks = 0
    }

    /// Check the key with its provider before saving, so a typo shows up here and not mid-sentence.
    func saveKey(groq isGroq: Bool) {
        let key = (isGroq ? groq : gemini).trimmingCharacters(in: .whitespacesAndNewlines)
        let provider = isGroq ? "Groq" : "Google"
        func note(_ s: String) { if isGroq { groqNote = s } else { geminiNote = s } }
        guard !key.isEmpty else { note("Paste a key first."); return }
        note("Checking key…")
        Task {
            do {
                let ok = try await (isGroq ? AI.keyWorks(groq: key) : AI.keyWorks(gemini: key))
                guard ok else { note("\(provider) rejected this key. Copy it again and paste it here."); return }
                if isGroq {
                    Store.groqKey = key; groq = ""; editingGroq = false
                } else {
                    Store.geminiKey = key; gemini = ""; editingGemini = false
                }
                note("")
            } catch {
                note("Couldn't reach \(provider). Check your internet and try again.")
            }
        }
    }

    func fix() {
        let text = tryText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { tryPhase = .failed("Type or say something first."); return }
        tryPhase = .loading
        copied = nil
        work?.cancel()
        work = Task {
            do {
                let r = try await AI.rewrite(text, tone: tryTone, geminiKey: Store.geminiKey, groqKey: Store.groqKey, picks: Store.picks)
                tryPhase = .ready(r.options, r.by)
            } catch {
                if !Task.isCancelled { tryPhase = .failed(AppDelegate.message(for: error)) }
            }
        }
    }

    func setTone(_ tone: String?) {
        tryTone = tone
        if !tryText.isEmpty, !isListening { fix() }
    }

    func speak() {
        if isListening { voice.complete(); return }
        Task {
            guard await Voice.authorize() else {
                tryPhase = .failed("Allow the microphone in step 3 first.")
                refresh()
                return
            }
            do {
                tryText = ""
                tryPhase = .listening
                try voice.start(partial: { self.tryText = $0 }) { heard in
                    if heard == nil { self.tryPhase = .failed("Didn't catch that. Click Speak and try again.") } else { self.fix() }
                }
            } catch {
                tryPhase = .failed(error.localizedDescription)
            }
        }
    }

    func copy(_ index: Int, _ text: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        Store.rememberPick(text)
        copied = index
        picks = Store.picks.count
    }
}

struct HomeView: View {
    @ObservedObject var m: HomeModel

    var body: some View {
        ScrollView { HomeContent(m: m) }
            .background(GridPaper())
            .environment(\.colorScheme, .light)
    }
}

/// The page itself, separate from the ScrollView so `--snapshot` can render it.
struct HomeContent: View {
    @ObservedObject var m: HomeModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            hero
            SectionTitle("Set up")
            InkCard { setup }
            SectionTitle("Try it here")
            InkCard { tryIt }
            SectionTitle("Use it anywhere")
            InkCard { howTo }
            SectionTitle("Your style")
            InkCard { style }
            Text("Spellsy · your words, just better")
                .font(.hand(18, bold: false))
                .foregroundStyle(Ink.muted)
                .frame(maxWidth: .infinity)
                .padding(.top, 28)
        }
        .foregroundStyle(Ink.ink)
        .padding(.horizontal, 34)
        .padding(.vertical, 26)
    }

    private var header: some View {
        HStack(spacing: 10) {
            Image(systemName: "sparkles")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(RoundedRectangle(cornerRadius: 9).fill(brand))
            Text("Spellsy").font(.hand(32))
        }
    }

    private var hero: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 0) {
                Text("Write it ").font(.hand(54))
                Text("right")
                    .font(.hand(54))
                    .foregroundStyle(Ink.red)
                    .padding(.horizontal, 12)
                    .overlay(
                        Ellipse()
                            .trim(from: 0.03, to: 0.98)
                            .stroke(Ink.red, style: StrokeStyle(lineWidth: 2.5, lineCap: .round))
                            .rotationEffect(.degrees(-4))
                            .padding(.vertical, 2)
                    )
            }
            Text("anywhere on your Mac.").font(.hand(26, bold: false)).foregroundStyle(Ink.accent)
            Text("Select text in any app and press ⌃⌥Space. Spellsy fixes the grammar, changes the tone, or writes up what you say.")
                .font(.serif(16.5))
                .foregroundStyle(Ink.muted)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 8)
        }
        .padding(.top, 20)
    }

    @ViewBuilder private var setup: some View {
        StepRow(done: m.trusted, title: "Allow Accessibility",
                note: m.trusted ? "Spellsy can copy and paste for you." : "So Spellsy can copy your selected text and paste the fix back.") {
            if !m.trusted { InkButton("Open settings", primary: true) { m.openAccessibility() } }
        }
        Dash()
        StepRow(done: !m.editingGemini, title: "Add your Gemini key",
                note: !m.editingGemini ? "Key saved." : (m.geminiNote.isEmpty ? "Free from Google AI Studio. It stays on this Mac." : m.geminiNote)) {
            if m.editingGemini {
                KeyField(placeholder: "Paste your Gemini key", text: $m.gemini, url: "https://aistudio.google.com/apikey") { m.saveKey(groq: false) }
            } else {
                TextLink("Change key") { m.editingGemini = true }
            }
        }
        Dash()
        StepRow(done: m.micOK, title: "Allow the microphone",
                note: m.micOK ? "Microphone allowed." : "So you can speak a message instead of typing it.") {
            if !m.micOK { InkButton("Allow") { m.allowMic() } }
        }
        Dash()
        StepRow(done: !m.editingGroq, title: "Groq backup (optional)",
                note: !m.editingGroq ? "Backup key saved." : (m.groqNote.isEmpty ? "Used only when Gemini is busy. Skip it if you like." : m.groqNote)) {
            if m.editingGroq {
                KeyField(placeholder: "Paste your Groq key", text: $m.groq, url: "https://console.groq.com/keys") { m.saveKey(groq: true) }
            } else {
                TextLink("Change key") { m.editingGroq = true }
            }
        }
        Dash()
        StepRow(done: m.loginOn, title: "Open at login",
                note: m.loginOn ? "Spellsy starts when you log in."
                    : LoginItem.available ? "So ⌃⌥Space still works after a restart." : "Move Spellsy to your Applications folder first.") {
            Toggle("Open at login", isOn: Binding(get: { m.loginOn }, set: { m.setLogin($0) }))
                .toggleStyle(.switch)
                .labelsHidden()
                .disabled(!LoginItem.available)
        }
    }

    private var tryIt: some View {
        VStack(alignment: .leading, spacing: 12) {
            ZStack(alignment: .topLeading) {
                TextEditor(text: $m.tryText)
                    .font(.serif(16))
                    .scrollContentBackground(.hidden)
                    .padding(8)
                    .frame(height: 92)
                if m.tryText.isEmpty {
                    Text(m.isListening ? "Listening… say your message" : "Type something messy, like: i will reach late by 10 min sorry traffic is to much")
                        .font(.serif(16))
                        .foregroundStyle(Ink.muted.opacity(0.7))
                        .padding(.horizontal, 13)
                        .padding(.vertical, 8)
                        .allowsHitTesting(false)
                }
            }
            .background(RoundedRectangle(cornerRadius: 10).fill(.white))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(m.isListening ? Ink.red : Ink.ink, lineWidth: 1.5))

            HStack(spacing: 10) {
                InkButton(m.isLoading ? "Fixing…" : "Fix it", primary: true) { m.fix() }
                InkButton(m.isListening ? "Done" : "Speak") { m.speak() }
                Spacer()
            }

            HStack(spacing: 6) {
                ForEach(tones, id: \.self) { t in
                    Button { m.setTone(t) } label: {
                        Text(t ?? "Fix")
                            .font(.hand(17, bold: m.tryTone == t))
                            .padding(.horizontal, 10)
                            .padding(.bottom, 2)
                            .foregroundStyle(m.tryTone == t ? .white : Ink.ink)
                            .background(Capsule().fill(m.tryTone == t ? Ink.ink : .white))
                            .overlay(Capsule().stroke(Ink.ink, lineWidth: 1.5))
                    }
                    .buttonStyle(.plain)
                }
            }

            switch m.tryPhase {
            case .ready(let options, let by):
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(options.enumerated()), id: \.offset) { i, text in
                        VersionRow(n: i + 1, text: text, copied: m.copied == i) { m.copy(i, text) }
                    }
                    Text("via \(by) · click a version to copy it").font(.serif(13.5)).foregroundStyle(Ink.muted)
                }
            case .loading:
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("Writing 3 versions…").font(.serif(15)).foregroundStyle(Ink.muted)
                }
            case .failed(let message):
                Text(message).font(.serif(15)).foregroundStyle(Ink.red).fixedSize(horizontal: false, vertical: true)
            case .idle, .listening:
                EmptyView()
            }
        }
    }

    private var howTo: some View {
        VStack(alignment: .leading, spacing: 6) {
            HowLine(n: 1, text: "Select text in any app: Mail, Slack, WhatsApp, Notes")
            HowLine(n: 2, text: "Press ⌃⌥Space")
            HowLine(n: 3, text: "Click a version, or press 1, 2 or 3. Done!")
            Text("Nothing selected? Press ⌃⌥Space and just speak. The fix is typed where your cursor is.")
                .font(.serif(15))
                .foregroundStyle(Ink.muted)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
        }
    }

    private var style: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(m.picks == 0 ? "Spellsy learns how you write from the versions you pick. Nothing learned yet."
                              : "Learned your style from \(m.picks) of your picks. They stay on this Mac.")
                .font(.serif(16))
                .fixedSize(horizontal: false, vertical: true)
            InkButton("Reset my style") { m.resetStyle() }
        }
    }
}

// MARK: - Sketchbook pieces

/// Graph paper: white with pale blue lines every 24 points.
struct GridPaper: View {
    var body: some View {
        Canvas { ctx, size in
            ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.white))
            var lines = Path()
            for x in stride(from: 0, through: size.width, by: 24) { lines.move(to: CGPoint(x: x, y: 0)); lines.addLine(to: CGPoint(x: x, y: size.height)) }
            for y in stride(from: 0, through: size.height, by: 24) { lines.move(to: CGPoint(x: 0, y: y)); lines.addLine(to: CGPoint(x: size.width, y: y)) }
            ctx.stroke(lines, with: .color(Ink.grid), lineWidth: 1)
        }
    }
}

/// A section heading with a yellow highlighter stroke behind it.
struct SectionTitle: View {
    let title: String
    init(_ title: String) { self.title = title }

    var body: some View {
        Text(title)
            .font(.hand(29))
            .padding(.horizontal, 6)
            .background(alignment: .bottom) { Rectangle().fill(Ink.highlight).frame(height: 15).offset(y: -4) }
            .padding(.top, 30)
            .padding(.bottom, 12)
            .accessibilityAddTraits(.isHeader)
    }
}

/// White card with an ink outline and a hard offset shadow.
struct InkCard<Content: View>: View {
    let content: Content
    init(@ViewBuilder _ content: () -> Content) { self.content = content() }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 14).fill(.white))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(Ink.ink, lineWidth: 2))
            .background(RoundedRectangle(cornerRadius: 14).fill(Ink.ink).offset(x: 4, y: 4))
    }
}

struct StepRow<Extra: View>: View {
    let done: Bool
    let title: String
    let note: String
    let extra: Extra

    init(done: Bool, title: String, note: String, @ViewBuilder extra: () -> Extra) {
        self.done = done
        self.title = title
        self.note = note
        self.extra = extra()
    }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            ZStack {
                Circle().fill(done ? Ink.green : .clear)
                Circle().stroke(done ? Ink.green : Ink.ink.opacity(0.35), lineWidth: 2)
                if done { Image(systemName: "checkmark").font(.system(size: 11, weight: .heavy)).foregroundStyle(.white) }
            }
            .frame(width: 24, height: 24)
            .padding(.top, 5)
            .accessibilityLabel(done ? "Done" : "To do")

            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.hand(24))
                Text(note)
                    .font(.serif(15))
                    .foregroundStyle(done ? Ink.green : Ink.muted)
                    .fixedSize(horizontal: false, vertical: true)
                extra.padding(.top, 8)
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 8)
    }
}

struct Dash: View {
    var body: some View {
        Line()
            .stroke(style: StrokeStyle(lineWidth: 1.5, dash: [6, 4]))
            .foregroundStyle(Ink.grid)
            .frame(height: 1)
            .padding(.vertical, 4)
    }

    private struct Line: Shape {
        func path(in rect: CGRect) -> Path {
            Path { p in p.move(to: CGPoint(x: 0, y: rect.midY)); p.addLine(to: CGPoint(x: rect.maxX, y: rect.midY)) }
        }
    }
}

struct InkButton: View {
    let label: String
    let primary: Bool
    let action: () -> Void

    init(_ label: String, primary: Bool = false, action: @escaping () -> Void) {
        self.label = label
        self.primary = primary
        self.action = action
    }

    var body: some View {
        Button(action: action) { Text(label).font(.hand(20)) }.buttonStyle(InkStyle(primary: primary))
    }

    private struct InkStyle: ButtonStyle {
        let primary: Bool

        func makeBody(configuration c: Configuration) -> some View {
            let shift: CGFloat = c.isPressed ? 2 : 0
            return c.label
                .foregroundStyle(primary ? .white : Ink.ink)
                .padding(.horizontal, 16)
                .padding(.top, 3)
                .padding(.bottom, 6)
                .background(RoundedRectangle(cornerRadius: 10).fill(primary ? Ink.ink : .white))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(Ink.ink, lineWidth: 2))
                .background(RoundedRectangle(cornerRadius: 10).fill(primary ? Ink.accent : Ink.ink).offset(x: 3 - shift, y: 3 - shift))
                .offset(x: shift, y: shift)
                .contentShape(Rectangle())
        }
    }
}

struct TextLink: View {
    let label: String
    let action: () -> Void
    init(_ label: String, action: @escaping () -> Void) { self.label = label; self.action = action }

    var body: some View {
        Button(action: action) { Text(label).font(.serif(14.5)).underline().foregroundStyle(Ink.accent) }
            .buttonStyle(.plain)
    }
}

struct KeyField: View {
    let placeholder: String
    @Binding var text: String
    let url: String
    let onSave: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SecureField(placeholder, text: $text)
                .textFieldStyle(.plain)
                .font(.serif(15))
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(RoundedRectangle(cornerRadius: 10).fill(.white))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(Ink.ink, lineWidth: 1.5))
                .onSubmit(onSave)
            HStack(spacing: 10) {
                InkButton("Save", primary: true, action: onSave)
                InkButton("Get a free key") { NSWorkspace.shared.open(URL(string: url)!) }
            }
        }
    }
}

struct HowLine: View {
    let n: Int
    let text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text("\(n)").font(.hand(26)).foregroundStyle(Ink.accent).frame(width: 18)
            Text(text).font(.hand(21, bold: false))
        }
    }
}

struct VersionRow: View {
    let n: Int
    let text: String
    let copied: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text("\(n)").font(.hand(22)).foregroundStyle(Ink.accent).frame(width: 16)
                Text(text)
                    .font(.serif(16))
                    .foregroundStyle(Ink.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .fixedSize(horizontal: false, vertical: true)
                Text(copied ? "Copied ✓" : "Copy").font(.hand(18)).foregroundStyle(copied ? Ink.green : Ink.muted)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 10).fill(Ink.grid.opacity(0.5)))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Copy version \(n): \(text)")
    }
}
