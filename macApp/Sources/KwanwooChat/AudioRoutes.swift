import CoreAudio
import SwiftUI
@preconcurrency import ChatAudio

struct AudioRoute: Identifiable, Equatable {
    let id: AudioDeviceID
    let name: String

    static func available(input: Bool) -> [Self] {
        var devices = address(kAudioHardwarePropertyDevices)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(1, &devices, 0, nil, &size) == noErr, size > 0 else { return [] }
        var ids = [AudioDeviceID](repeating: 0, count: Int(size) / MemoryLayout<AudioDeviceID>.size)
        guard AudioObjectGetPropertyData(1, &devices, 0, nil, &size, &ids) == noErr else { return [] }
        var streams = address(kAudioDevicePropertyStreams)
        streams.mScope = input ? kAudioDevicePropertyScopeInput : kAudioDevicePropertyScopeOutput
        return ids.compactMap { id in
            var length: UInt32 = 0
            guard AudioObjectGetPropertyDataSize(id, &streams, 0, nil, &length) == noErr, length > 0 else { return nil }
            var selector = address(kAudioObjectPropertyName)
            var name: Unmanaged<CFString>?
            length = UInt32(MemoryLayout.size(ofValue: name))
            guard AudioObjectGetPropertyData(id, &selector, 0, nil, &length, &name) == noErr, let name else { return nil }
            return Self(id: id, name: name.takeRetainedValue() as String)
        }
    }

    static func current(input: Bool) -> AudioDeviceID {
        var selector = address(input ? kAudioHardwarePropertyDefaultInputDevice : kAudioHardwarePropertyDefaultOutputDevice)
        var id: AudioDeviceID = 0
        var size = UInt32(MemoryLayout.size(ofValue: id))
        _ = AudioObjectGetPropertyData(1, &selector, 0, nil, &size, &id)
        return id
    }

    static func address(_ selector: AudioObjectPropertySelector) -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal,
                                   mElement: kAudioObjectPropertyElementMain)
    }
}

@MainActor @Observable
final class AudioRoutes {
    private(set) var inputs: [AudioRoute] = []
    private(set) var outputs: [AudioRoute] = []
    private(set) var input: AudioDeviceID = 0
    private(set) var output: AudioDeviceID = 0
    private weak var native: NativeCallMedia?
    @ObservationIgnored private var listener: AudioObjectPropertyListenerBlock?
    private let events = [kAudioHardwarePropertyDevices, kAudioHardwarePropertyDefaultInputDevice,
                          kAudioHardwarePropertyDefaultOutputDevice]

    func attach(_ native: NativeCallMedia) {
        self.native = native
        let handler: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            Task { @MainActor in self?.refresh() }
        }
        listener = handler
        for event in events {
            var address = AudioRoute.address(event)
            AudioObjectAddPropertyListenerBlock(1, &address, .main, handler)
        }
        refresh()
    }

    func detach() {
        if let listener {
            for event in events {
                var address = AudioRoute.address(event)
                AudioObjectRemovePropertyListenerBlock(1, &address, .main, listener)
            }
        }
        listener = nil
        native = nil
    }

    func refresh() {
        guard native != nil else { return }
        inputs = AudioRoute.available(input: true)
        outputs = AudioRoute.available(input: false)
        if !inputs.contains(where: { $0.id == input }) { input = 0 }
        if !outputs.contains(where: { $0.id == output }) { output = 0 }
        select(input, mic: true)
        select(output, mic: false)
    }

    func select(_ id: AudioDeviceID, mic: Bool) {
        if mic { input = id } else { output = id }
        native?.setRoute(mic: mic, id: id == 0 ? AudioRoute.current(input: mic) : id)
    }
}

struct AudioRouteButton: View {
    @Bindable var call: CallSession
    @State private var show = false
    var body: some View {
        Button { call.audio.refresh(); show = true } label: {
            VStack(spacing: 7) {
                Image(systemName: "slider.horizontal.3").font(.system(size: 19)).frame(width: 46, height: 46)
                    .background(.white.opacity(0.14), in: Circle())
                Text("소리 설정").font(.caption)
            }.frame(width: 68)
        }.buttonStyle(.plain).disabled(!call.ready)
            .popover(isPresented: $show) {
                VStack(alignment: .leading, spacing: 14) {
                    Text("통화 오디오").font(.headline)
                    if !call.listenOnly { devices(true) }
                    devices(false)
                    if call.video && !call.listenOnly {
                        Divider()
                        Toggle("화면 공유에 시스템 소리 포함", isOn: $call.systemAudio)
                            .disabled(call.sharing || call.choosingScreen)
                        Text("공유할 창 외에 다른 앱의 소리도 전송됩니다. 마이크를 음소거해도 계속 공유됩니다.")
                            .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    }
                }.padding(18).frame(width: 310)
            }
    }

    private func devices(_ mic: Bool) -> some View {
        let audio = call.audio
        return Picker(mic ? "마이크" : "스피커", selection: Binding(
            get: { mic ? audio.input : audio.output }, set: { audio.select($0, mic: mic) })) {
            Text("시스템 기본 장치").tag(AudioDeviceID(0))
            ForEach(mic ? audio.inputs : audio.outputs) { route in Text(route.name).tag(route.id) }
        }
    }
}
