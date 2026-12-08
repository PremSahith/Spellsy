import AVFoundation
import Speech

/// Listens to the microphone and turns speech into text, stopping on its own after a short pause.
@MainActor
final class Voice {
    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silence: Task<Void, Never>?
    private var finish: ((String?) -> Void)?
    private var heard = ""

    /// Asks for speech recognition and microphone access (macOS shows its own prompts the first time).
    static func authorize() async -> Bool {
        let speech = await withCheckedContinuation { c in
            SFSpeechRecognizer.requestAuthorization { c.resume(returning: $0 == .authorized) }
        }
        return speech ? await AVCaptureDevice.requestAccess(for: .audio) : false
    }

    /// `partial` gets the live transcript; `done` gets the final text, or nil if nothing was heard.
    func start(partial: @escaping @MainActor (String) -> Void, done: @escaping @MainActor (String?) -> Void) throws {
        stop()
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-IN")) ?? SFSpeechRecognizer(),
              recognizer.isAvailable else {
            throw AI.Failure(message: "Speech recognition isn't available right now. Try again in a moment.")
        }
        let req = SFSpeechAudioBufferRecognitionRequest()
        req.shouldReportPartialResults = true
        req.addsPunctuation = true
        // Keep the voice on this Mac when it can be recognised here.
        if recognizer.supportsOnDeviceRecognition { req.requiresOnDeviceRecognition = true }

        Self.tap(engine.inputNode, into: req)
        engine.prepare()
        try engine.start()

        request = req
        finish = done
        heard = ""
        task = recognizer.recognitionTask(with: req) { @Sendable [weak self] result, error in
            let text = result?.bestTranscription.formattedString
            let isFinal = result?.isFinal ?? false
            let failed = error != nil
            Task { @MainActor in
                guard let self, self.finish != nil else { return }
                if let text {
                    self.heard = text
                    partial(text)
                    self.armSilence(after: 1.6)
                }
                if isFinal || failed { self.complete() }
            }
        }
        armSilence(after: 8)  // nothing said at all: give up
    }

    /// Stop listening now and hand over what was heard.
    func complete() {
        guard let done = finish else { return }
        let text = heard.trimmingCharacters(in: .whitespacesAndNewlines)
        stop()
        done(text.isEmpty ? nil : text)
    }

    /// Stop without reporting anything.
    func stop() {
        finish = nil
        silence?.cancel()
        guard let req = request else { return }  // never started: don't wake the microphone
        engine.stop()
        engine.inputNode.removeTap(onBus: 0)
        req.endAudio()
        task?.cancel()
        request = nil
        task = nil
    }

    private func armSilence(after seconds: Double) {
        silence?.cancel()
        silence = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { self?.complete() }
        }
    }

    /// Built outside the main actor: the audio tap runs on an audio thread.
    private nonisolated static func tap(_ input: AVAudioInputNode, into req: SFSpeechAudioBufferRecognitionRequest) {
        nonisolated(unsafe) let req = req
        input.installTap(onBus: 0, bufferSize: 1024, format: input.outputFormat(forBus: 0)) { @Sendable buffer, _ in
            req.append(buffer)
        }
    }
}
