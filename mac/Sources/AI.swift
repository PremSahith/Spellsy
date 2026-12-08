import Foundation

/// Asks Gemini (then Groq as a backup) for 3 rewrites. Mirrors the Android app's Gemini.kt.
enum AI {
    struct Rewrite { let options: [String]; let by: String }

    /// `retriable` failures (busy, rate-limited, slow) fall through to the next model.
    struct Failure: LocalizedError {
        let message: String
        var retriable = false
        var errorDescription: String? { message }
    }

    // Tried in order: free models are often busy or rate-limited.
    static let models = ["gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.1-flash-lite"]
    static let groqModel = "openai/gpt-oss-120b"

    static let system = """
    You help the user write: chat messages, emails, posts and notes. Write in English.
    Fix grammar, spelling and awkward phrasing. Keep the meaning and roughly the length, keep it natural,
    and do not add new facts, greetings or sign-offs the user did not write. Keep line breaks that structure the text.
    The text is often dictated by voice: drop filler words (uh, um, like, so, basically), repeated words and false starts.
    Every version must fix the mistakes; never return the text unchanged.
    Return exactly 3 different versions.
    """

    static func rewrite(_ text: String, tone: String?, geminiKey: String, groqKey: String, picks: [String]) async throws -> Rewrite {
        if geminiKey.isEmpty && groqKey.isEmpty {
            throw Failure(message: "No API key yet. Open Spellsy Settings from the ✨ menu and paste your Gemini key.")
        }
        let toneLine = tone.map { "Make the tone: \($0)." } ?? "Keep the user's own tone."
        // Past picks go in the system text: in the user turn the model echoes them back as answers.
        var sys = system
        if !picks.isEmpty {
            sys += "\n\nThe user's writing style, from text they chose before (copy the style only, never these words or ideas):\n"
                + picks.map { "- \($0)" }.joined(separator: "\n")
        }
        let prompt = "\(toneLine)\n\nText:\n\(text)"

        var attempts: [(String, () async throws -> [String])] = []
        if !geminiKey.isEmpty { for m in models { attempts.append(("Gemini", { try await gemini(m, geminiKey, sys, prompt) })) } }
        if !groqKey.isEmpty { attempts.append(("Groq", { try await groq(groqKey, sys, prompt) })) }

        var last = Failure(message: "AI is busy right now. Try again.", retriable: true)
        for (by, run) in attempts {
            do {
                return Rewrite(options: try await run(), by: by)
            } catch let f as Failure where f.retriable {
                last = f
            } catch let e as URLError where e.code == .timedOut {
                last = Failure(message: "AI is slow right now. Try again.", retriable: true)
            }
        }
        throw last
    }

    private static func gemini(_ model: String, _ key: String, _ sys: String, _ prompt: String) async throws -> [String] {
        let body: [String: Any] = [
            "system_instruction": ["parts": [["text": sys + "\nReply as a JSON array of strings."]]],
            "contents": [["role": "user", "parts": [["text": prompt]]]],
            "generationConfig": [
                "responseMimeType": "application/json",
                "responseSchema": ["type": "ARRAY", "items": ["type": "STRING"]],
            ],
        ]
        let json = try await post("https://generativelanguage.googleapis.com/v1beta/models/\(model):generateContent",
                                  headers: ["x-goog-api-key": key], body: body, who: "Gemini")
        let candidate = ((json as? [String: Any])?["candidates"] as? [[String: Any]])?.first
        let parts = (candidate?["content"] as? [String: Any])?["parts"] as? [[String: Any]]
        let text = parts?.first?["text"] as? String ?? ""
        return try strings(try? JSONSerialization.jsonObject(with: Data(text.utf8)))
    }

    /// Groq's OpenAI-style API; JSON mode needs an object, so the versions come back under "options".
    private static func groq(_ key: String, _ sys: String, _ prompt: String) async throws -> [String] {
        let body: [String: Any] = [
            "model": groqModel,
            "messages": [
                ["role": "system", "content": sys + "\nReply as JSON: {\"options\": [\"...\", \"...\", \"...\"]}"],
                ["role": "user", "content": prompt],
            ],
            "response_format": ["type": "json_object"],
        ]
        let json = try await post("https://api.groq.com/openai/v1/chat/completions",
                                  headers: ["Authorization": "Bearer \(key)"], body: body, who: "Groq")
        let choice = ((json as? [String: Any])?["choices"] as? [[String: Any]])?.first
        let content = (choice?["message"] as? [String: Any])?["content"] as? String ?? ""
        let obj = (try? JSONSerialization.jsonObject(with: Data(content.utf8))) as? [String: Any]
        return try strings(obj?["options"])
    }

    private static func post(_ url: String, headers: [String: String], body: [String: Any], who: String) async throws -> Any {
        var req = URLRequest(url: URL(string: url)!, timeoutInterval: 12)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Spellsy", forHTTPHeaderField: "User-Agent")
        headers.forEach { req.setValue($1, forHTTPHeaderField: $0) }
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let json = try? JSONSerialization.jsonObject(with: data)
        if code == 429 { throw Failure(message: "Free limit reached for now. Try again in a minute.", retriable: true) }
        if code >= 500 || code == 404 { throw Failure(message: "\(who) is busy right now. Try again.", retriable: true) }
        guard (200..<300).contains(code), let json else {
            let msg = ((json as? [String: Any])?["error"] as? [String: Any])?["message"] as? String
                ?? String(decoding: data.prefix(200), as: UTF8.self)
            throw Failure(message: "\(who) error \(code): \(msg)")
        }
        return json
    }

    private static func strings(_ any: Any?) throws -> [String] {
        let list = (any as? [Any] ?? [])
            .compactMap { ($0 as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !list.isEmpty else { throw Failure(message: "The AI returned no suggestions. Try again.", retriable: true) }
        return Array(list.prefix(3))
    }

    /// True if the provider accepts the key.
    static func keyWorks(gemini key: String) async throws -> Bool {
        try await get("https://generativelanguage.googleapis.com/v1beta/models/\(models[0])", ["x-goog-api-key": key])
    }

    static func keyWorks(groq key: String) async throws -> Bool {
        try await get("https://api.groq.com/openai/v1/models", ["Authorization": "Bearer \(key)"])
    }

    private static func get(_ url: String, _ headers: [String: String]) async throws -> Bool {
        var req = URLRequest(url: URL(string: url)!, timeoutInterval: 10)
        req.setValue("Spellsy", forHTTPHeaderField: "User-Agent")
        headers.forEach { req.setValue($1, forHTTPHeaderField: $0) }
        let (_, resp) = try await URLSession.shared.data(for: req)
        return (resp as? HTTPURLResponse)?.statusCode == 200
    }
}

/// Keys and style examples, kept in this Mac's user defaults (never in the app bundle).
enum Store {
    private static let d = UserDefaults.standard

    static var geminiKey: String {
        get { d.string(forKey: "gemini_key") ?? "" }
        set { d.set(newValue, forKey: "gemini_key") }
    }

    static var groqKey: String {
        get { d.string(forKey: "groq_key") ?? "" }
        set { d.set(newValue, forKey: "groq_key") }
    }

    static var picks: [String] { d.stringArray(forKey: "picks") ?? [] }

    static func rememberPick(_ text: String) { d.set(Array((picks + [String(text.prefix(200))]).suffix(8)), forKey: "picks") }

    static func forgetPicks() { d.removeObject(forKey: "picks") }
}
