import AVFoundation
import CallKit
import Foundation
import Shared
import UIKit
import WebRTC

/// A CallKit provider for one already initiated or accepted room call.
final class CallAudio: NSObject, CXProviderDelegate {
    private let uuid = UUID()
    private let controller = CXCallController()
    private let provider: CXProvider
    private let audio = RTCAudioSession.sharedInstance()
    private var previous: RTCAudioSessionConfiguration?
    private var previousInput: AVAudioSessionPortDescription?
    private var activation: AVAudioSession?
    private var directAudio = false
    private var incoming = false
    private var closed = false
    private var registered = false
    private var requestSpeaker = false
    private var pending: ((Bool) -> Void)?
    private var pendingEnd = false
    var onMute: ((Bool) -> Void)?
    var onEnd: (() -> Void)?
    var onOutput: ((Bool) -> Void)?

    override init() {
        let config = CXProviderConfiguration()
        config.supportsVideo = true
        config.maximumCallGroups = 1
        config.maximumCallsPerCallGroup = 1
        config.supportedHandleTypes = [.generic]
        config.includesCallsInRecents = false
        provider = CXProvider(configuration: config)
        super.init()
        provider.setDelegate(self, queue: .main)
    }

    func start(video: Bool, incoming: Bool, roomVoice: Bool = false, completion: @escaping (Bool) -> Void) {
        self.incoming = incoming
        pending = completion
        previous = RTCAudioSessionConfiguration.current()
        previousInput = AVAudioSession.sharedInstance().preferredInput
        audio.useManualAudio = true
        audio.isAudioEnabled = false
        NotificationCenter.default.addObserver(self, selector: #selector(routeChanged),
            name: AVAudioSession.routeChangeNotification, object: nil)
        if roomVoice { fallback(); return }
        let name = video ? "영상 통화" : "음성 통화"
        let handle = CXHandle(type: .generic, value: name)
        let update = CXCallUpdate()
        update.remoteHandle = handle
        update.localizedCallerName = name
        update.hasVideo = video
        update.supportsHolding = false
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsDTMF = false
        if incoming {
            // The user has already tapped Receive in the room invitation.
            provider.reportNewIncomingCall(with: uuid, update: update) { [weak self] error in
                DispatchQueue.main.async {
                    guard let self, !self.closed else { return }
                    guard error == nil else { self.fallback(); return }
                    self.registered = true
                    self.request(CXAnswerCallAction(call: self.uuid))
                }
            }
        } else {
            let action = CXStartCallAction(call: uuid, handle: handle)
            action.isVideo = video
            request(action)
        }
    }

    private func request(_ action: CXAction) {
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if error != nil {
                DispatchQueue.main.async {
                    guard let self, !self.closed, self.pending != nil else { return }
                    self.fallback()
                }
            }
        }
    }

    private func complete(_ success: Bool) {
        let block = pending
        pending = nil
        block?(success)
    }

    // CallKit is unavailable on some devices. Use the same background audio category there.
    private func fallback() {
        if registered { provider.reportCall(with: uuid, endedAt: Date(), reason: .failed) }
        registered = false
        audio.lockForConfiguration()
        do {
            try audio.setConfiguration(RTCAudioSessionConfiguration.webRTC(), active: true)
            directAudio = true
            audio.unlockForConfiguration()
            audio.isAudioEnabled = true
            complete(true)
        } catch {
            audio.unlockForConfiguration()
            complete(false)
        }
    }

    private func configure(_ action: CXCallAction) {
        guard !closed, action.callUUID == uuid else { action.fail(); return }
        registered = true
        audio.lockForConfiguration()
        do {
            // CallKit activates the audio session after the action is fulfilled.
            try audio.setConfiguration(RTCAudioSessionConfiguration.webRTC())
            audio.unlockForConfiguration()
            action.fulfill()
            complete(true)
        } catch {
            audio.unlockForConfiguration()
            action.fail()
            complete(false)
        }
    }

    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        configure(action)
        if registered && !closed {
            provider.reportOutgoingCall(with: uuid, startedConnectingAt: Date())
        }
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) { configure(action) }

    func connected() {
        if registered && !incoming { provider.reportOutgoingCall(with: uuid, connectedAt: Date()) }
    }

    func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        guard !closed, !directAudio else { return }
        activation = audioSession
        audio.audioSessionDidActivate(audioSession)
        audio.isAudioEnabled = true
        if requestSpeaker { _ = speaker(true) }
        routeChanged()
    }

    func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        deactivate()
    }

    private func deactivate() {
        guard let session = activation else { return }
        activation = nil
        audio.isAudioEnabled = false
        audio.audioSessionDidDeactivate(session)
    }

    @objc private func routeChanged() {
        DispatchQueue.main.async { [weak self] in
            guard let self, !self.closed else { return }
            let outputs = AVAudioSession.sharedInstance().currentRoute.outputs
            self.onOutput?(outputs.contains { $0.portType == .builtInSpeaker })
        }
    }

    func speaker(_ enabled: Bool) -> Bool {
        guard !closed else { return false }
        requestSpeaker = enabled
        if !directAudio && activation == nil { return true }
        audio.lockForConfiguration()
        defer { audio.unlockForConfiguration() }
        do {
            try audio.overrideOutputAudioPort(enabled ? .speaker : .none)
            return true
        } catch {
            return false
        }
    }

    func devices() -> [CallAudioDevice] {
        guard !closed else { return [] }
        let session = AVAudioSession.sharedInstance()
        let inputs = session.availableInputs ?? []
        let route = session.currentRoute
        var choices = inputs.map { input in
            CallAudioDevice(id: "mic-" + input.uid, label: input.portName, input: true,
                            selected: route.inputs.contains { $0.uid == input.uid })
        }
        choices.append(CallAudioDevice(id: "speaker", label: "스피커", input: false,
                                       selected: route.outputs.contains { $0.portType == .builtInSpeaker }))
        for input in inputs {
            let output: AVAudioSession.Port
            let label: String
            switch input.portType {
            case .builtInMic:
                guard UIDevice.current.userInterfaceIdiom == .phone else { continue }
                output = .builtInReceiver
                label = "수화기"
            case .bluetoothHFP, .bluetoothLE, .usbAudio, .headsetMic:
                output = input.portType == .headsetMic ? .headphones : input.portType
                label = input.portName
            default: continue
            }
            let selected = route.outputs.contains { $0.portType == output } &&
                route.inputs.contains { $0.uid == input.uid }
            choices.append(CallAudioDevice(id: "out-" + input.uid, label: label, input: false, selected: selected))
        }
        if let current = route.outputs.first, !choices.contains(where: { !$0.input && $0.selected }) {
            choices.append(CallAudioDevice(id: "current", label: current.portName, input: false, selected: true))
        }
        return choices
    }

    func select(_ id: String) -> Bool {
        guard !closed else { return false }
        if id == "speaker" { return speaker(true) }
        if id == "current" { return true }
        let session = AVAudioSession.sharedInstance()
        guard id.hasPrefix("mic-") || id.hasPrefix("out-"),
              let input = session.availableInputs?.first(where: { $0.uid == String(id.dropFirst(4)) }) else { return false }
        audio.lockForConfiguration()
        defer { audio.unlockForConfiguration() }
        do {
            // iOS routes the mic and playback together for HFP and wired headsets.
            if id.hasPrefix("out-") || input.portType != .builtInMic {
                try audio.overrideOutputAudioPort(.none)
                requestSpeaker = false
            }
            try session.setPreferredInput(input)
            routeChanged()
            return true
        } catch {
            return false
        }
    }

    func mute(_ muted: Bool) {
        guard registered, !closed else { return }
        controller.request(CXTransaction(action: CXSetMutedCallAction(call: uuid, muted: muted))) { _ in }
    }

    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        guard !closed, action.callUUID == uuid else { action.fail(); return }
        onMute?(action.isMuted)
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        pendingEnd = true
        action.fulfill()
        finishFromSystem()
    }

    func providerDidReset(_ provider: CXProvider) {
        if registered && !closed { finishFromSystem() }
    }

    private func finishFromSystem() {
        if closed { return }
        registered = false
        if pending != nil { complete(false) } else { onEnd?() }
    }

    func close() {
        guard !closed else { return }
        closed = true
        pending = nil
        NotificationCenter.default.removeObserver(self)
        if registered && !pendingEnd {
            provider.reportCall(with: uuid, endedAt: Date(), reason: .remoteEnded)
        }
        provider.invalidate()
        guard let previous else { return }
        deactivate()
        audio.isAudioEnabled = false
        audio.lockForConfiguration()
        try? AVAudioSession.sharedInstance().setPreferredInput(previousInput)
        if directAudio {
            try? audio.overrideOutputAudioPort(.none)
            try? audio.setActive(false)
        }
        try? audio.setConfiguration(previous)
        audio.unlockForConfiguration()
        audio.useManualAudio = false
    }
}
