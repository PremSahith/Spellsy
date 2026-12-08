import AppKit
import Combine
import SwiftUI

let brand = Color(red: 0x0F / 255, green: 0x6E / 255, blue: 0x56 / 255)
let tones: [String?] = [nil, "Casual", "Formal", "Polite", "Short", "Polished"]

/// What the popup shows; the app delegate drives it.
@MainActor
final class PopupModel: ObservableObject {
    enum Phase { case listening(String), loading, ready([String], String), failed(String) }

    @Published var phase = Phase.loading
    @Published var tone: String?
    @Published var hovered: Int?
    @Published var original: String
    var onUse: (String) -> Void = { _ in }
    var onTone: (String?) -> Void = { _ in }
    var onRetry: () -> Void = {}
    var onMic: () -> Void = {}

    var isListening: Bool {
        if case .listening = phase { return true }
        return false
    }

    init(original: String) { self.original = original }

    var options: [String] {
        if case .ready(let o, _) = phase { return o }
        return []
    }
}

struct PopupView: View {
    @ObservedObject var m: PopupModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("Spellsy", systemImage: "sparkles")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(brand)
                Spacer()
                if case .ready(_, let by) = m.phase {
                    Text("via \(by)").font(.system(size: 11)).foregroundStyle(.secondary)
                }
                if !m.isListening {
                    Button(action: m.onMic) {
                        Image(systemName: "mic").font(.system(size: 12, weight: .medium)).foregroundStyle(brand)
                    }
                    .buttonStyle(.plain)
                    .help("Speak your message instead")
                    .accessibilityLabel("Speak your message")
                }
            }

            if !m.original.isEmpty && !m.isListening {
                Text(m.original)
                    .strikethrough()
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            switch m.phase {
            case .listening(let heard):
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "mic.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(.white)
                        .frame(width: 28, height: 28)
                        .background(Circle().fill(Color.red))
                        .symbolEffect(.pulse)
                    Text(heard.isEmpty ? "Listening… say your message" : heard)
                        .font(.system(size: 13))
                        .foregroundStyle(heard.isEmpty ? .secondary : .primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 5)
                }
                .frame(minHeight: 56, alignment: .top)
                Text("Pause when you're done · Return to finish now · Esc to cancel")
                    .font(.system(size: 10.5))
                    .foregroundStyle(.tertiary)
            case .loading:
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("Writing 3 versions…").foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, minHeight: 64)
            case .ready(let options, _):
                VStack(spacing: 6) {
                    ForEach(Array(options.enumerated()), id: \.offset) { i, text in
                        OptionRow(n: i + 1, text: text, hover: m.hovered == i) { m.onUse(text) }
                            .onHover { m.hovered = $0 ? i : (m.hovered == i ? nil : m.hovered) }
                    }
                }
            case .failed(let message):
                VStack(alignment: .leading, spacing: 8) {
                    Text(message).font(.system(size: 13)).fixedSize(horizontal: false, vertical: true)
                    if !m.original.isEmpty { Button("Try again") { m.onRetry() } }
                }
                .padding(.vertical, 4)
            }

            if !m.original.isEmpty && !m.isListening {
                HStack(spacing: 6) {
                    ForEach(tones, id: \.self) { t in
                        ToneChip(label: t ?? "Fix", on: m.tone == t) { m.onTone(t) }
                    }
                }
                Text("Click or press 1–3 to replace your text · Esc to close")
                    .font(.system(size: 10.5))
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(14)
        .frame(width: 440)
        .background(.regularMaterial)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Color.primary.opacity(0.1)))
    }
}

private struct OptionRow: View {
    let n: Int
    let text: String
    let hover: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 10) {
                Text("\(n)")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(hover ? .white : brand)
                    .frame(width: 18, height: 18)
                    .background(Circle().fill(hover ? brand : brand.opacity(0.12)))
                Text(text)
                    .font(.system(size: 13))
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(RoundedRectangle(cornerRadius: 9).fill(hover ? brand.opacity(0.10) : Color.primary.opacity(0.04)))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Version \(n): \(text)")
    }
}

private struct ToneChip: View {
    let label: String
    let on: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 11.5, weight: on ? .semibold : .regular))
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .foregroundStyle(on ? .white : .primary)
                .background(Capsule().fill(on ? brand : Color.primary.opacity(0.07)))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// Settings form state. (SwiftUI's @State needs a compiler plugin the Command Line Tools lack.)
@MainActor
final class SettingsModel: ObservableObject {
    @Published var gemini = Store.geminiKey
    @Published var groq = Store.groqKey
    @Published var status = ""
    @Published var trusted = AXIsProcessTrusted()
    @Published var picks = Store.picks.count
}

struct SettingsView: View {
    @ObservedObject var s: SettingsModel
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        Form {
            Section("1. Permission") {
                HStack {
                    Image(systemName: s.trusted ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                        .foregroundStyle(s.trusted ? .green : .orange)
                    Text(s.trusted ? "Spellsy can copy and paste for you." : "Allow Spellsy in Accessibility so it can copy and paste for you.")
                    Spacer()
                    if !s.trusted {
                        Button("Open Settings") {
                            NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility")!)
                        }
                    }
                }
            }
            Section("2. Gemini key") {
                SecureField("Paste your Gemini key", text: $s.gemini)
                Link("Get a free key at Google AI Studio", destination: URL(string: "https://aistudio.google.com/apikey")!)
            }
            Section("3. Groq backup (optional)") {
                SecureField("Paste your Groq key", text: $s.groq)
                Link("Get a free key at Groq", destination: URL(string: "https://console.groq.com/keys")!)
            }
            Section {
                HStack {
                    Text(s.status).foregroundStyle(.secondary)
                    Spacer()
                    Button("Save keys", action: save).keyboardShortcut(.defaultAction)
                }
            }
            Section("How to use") {
                Text("Select text in any app and press \(HotKey.label). Pick a version and it replaces your selection.")
                HStack {
                    Text(s.picks == 0 ? "No style learned yet." : "Learned your style from \(s.picks) picks.")
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button("Reset my style") { Store.forgetPicks(); s.picks = 0 }
                }
            }
        }
        .formStyle(.grouped)
        .frame(width: 480, height: 620)  // a grouped Form has no natural height of its own
        .onReceive(tick) { _ in s.trusted = AXIsProcessTrusted() }
    }

    /// Check each key with its provider before saving, so a typo shows up here and not mid-sentence.
    private func save() {
        let g = s.gemini.trimmingCharacters(in: .whitespacesAndNewlines)
        let q = s.groq.trimmingCharacters(in: .whitespacesAndNewlines)
        if g.isEmpty && q.isEmpty { s.status = "Paste your Gemini key first."; return }
        s.status = "Checking…"
        Task { @MainActor in
            do {
                if !g.isEmpty, try await !AI.keyWorks(gemini: g) { s.status = "Google rejected the Gemini key. Copy it again."; return }
                if !q.isEmpty, try await !AI.keyWorks(groq: q) { s.status = "Groq rejected the Groq key. Copy it again."; return }
                Store.geminiKey = g
                Store.groqKey = q
                s.status = "Saved ✓"
            } catch {
                s.status = "Couldn't reach the AI. Check your internet."
            }
        }
    }
}
