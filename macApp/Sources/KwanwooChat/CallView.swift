import SwiftUI

struct CallMenu: View {
    let calls: CallCenter
    let room: Room
    var body: some View {
        Menu {
            Button("음성 통화", systemImage: "phone") { calls.dial(room, video: false) }
            Button("영상 통화", systemImage: "video") { calls.dial(room, video: true) }
        } label: {
            Image(systemName: "phone").font(.system(size: 15))
        }
        .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize()
        .disabled(calls.incoming != nil || calls.session != nil)
        .help("음성·영상 통화")
    }
}

struct CallBanner: View {
    let inbox: Inbox
    private var calls: CallCenter { inbox.calls }

    var body: some View {
        if let invitation = calls.incoming {
            let room = inbox.rooms.first { $0.id == invitation.roomId }
            HStack(spacing: 14) {
                Image(systemName: invitation.video == true ? "video.fill" : "phone.fill")
                    .font(.title3).foregroundStyle(.white).frame(width: 38, height: 38)
                    .background(Color.green.gradient, in: Circle())
                VStack(alignment: .leading, spacing: 4) {
                    Text("\(invitation.caller)님의 \(invitation.label)").font(.headline).lineLimit(1)
                    Text(calls.problem ?? (room?.isGroup == true ? room?.title ?? "" : "전화가 왔습니다"))
                        .foregroundStyle(.secondary).font(.callout).lineLimit(2)
                }
                Spacer()
                Button("거절", systemImage: "phone.down.fill") { Task { await calls.decline() } }
                    .buttonStyle(.borderedProminent).tint(.red)
                Button("듣기만", systemImage: "headphones") {
                    calls.accept(title: room?.title ?? invitation.caller, listenOnly: true)
                }
                Button("받기", systemImage: invitation.video == true ? "video.fill" : "phone.fill") {
                    calls.accept(title: room?.title ?? invitation.caller)
                }.buttonStyle(.borderedProminent).tint(.green)
            }.controlSize(.large).disabled(calls.rejecting)
                .padding(.horizontal, 22).padding(.vertical, 13).background(.regularMaterial)
            Divider()
        } else if let call = calls.session, call.compact {
            HStack(spacing: 14) {
                Button { call.hidePanel(); call.compact = false } label: {
                    Label(call.title, systemImage: call.video ? "video.fill" : "phone.fill").lineLimit(1)
                }.buttonStyle(.plain).font(.headline).help("통화 화면 열기")
                Text(call.status).monospacedDigit()
                Spacer()
                if call.sharing {
                    Button("공유 중지") { call.toggleShare() }.tint(.orange)
                }
                if call.listenOnly {
                    Label("듣기만", systemImage: "headphones")
                } else {
                    Button(call.micOn ? "음소거" : "음소거 해제", systemImage: call.micOn ? "mic.fill" : "mic.slash.fill") {
                        call.toggleMic()
                    }.disabled(!call.ready)
                }
                Button("통화 보기") { call.hidePanel(); call.compact = false }
                Button("종료", systemImage: "phone.down.fill") { calls.hangUp() }
                    .buttonStyle(.borderedProminent).tint(.red)
            }
            .padding(.horizontal, 20).padding(.vertical, 12)
            .background(Color(red: 0.10, green: 0.15, blue: 0.24)).environment(\.colorScheme, .dark)
        }
    }
}

struct CallView: View {
    let calls: CallCenter
    let call: CallSession
    @State private var focus: String?
    @State private var selectCamera = false
    private var participants: [CallPeer] {
        call.peers.values.filter(\.active).sorted { ($0.name, $0.id) < ($1.name, $1.id) }
    }

    var body: some View {
        VStack(spacing: 14) {
            HStack(spacing: 12) {
                Image(systemName: call.video ? "video.fill" : "phone.fill").foregroundStyle(.white.opacity(0.8))
                Text(call.title).font(.title3.bold()).lineLimit(1)
                if participants.count > 1 { Label("\(participants.count + 1)명", systemImage: "person.2.fill").font(.callout) }
                Spacer()
                if call.ended == nil {
                    if call.sharing {
                        Label("화면 공유 중", systemImage: "rectangle.on.rectangle").foregroundStyle(.orange)
                    }
                    Button("작은 창", systemImage: "pip.enter") { call.showPanel() }.buttonStyle(.plain)
                    Button("채팅으로", systemImage: "arrow.down.right.and.arrow.up.left") { call.compact = true }
                        .buttonStyle(.plain).help("통화를 유지하고 채팅하기")
                }
            }
            if call.ended != nil { summary }
            else {
                stage
                VStack(spacing: 5) {
                    HStack(spacing: 7) {
                        Circle().fill(call.connected ? .green : .orange).frame(width: 7, height: 7)
                        Text(call.status).font(.callout).monospacedDigit()
                        if call.listenOnly { Label("듣기만", systemImage: "headphones") }
                    }
                    ForEach(call.peers.values.filter(\.active).sorted { $0.id < $1.id }, id: \.id) { peer in
                        Text(peer.name + " · " + (call.peerMedia[peer.id] ?? peer.state.rawValue))
                    }
                    if let quality = call.quality {
                        CallQualityControl(call: call, sample: quality)
                    }
                    if let warning = call.warning {
                        Text(warning).foregroundStyle(.orange).lineLimit(2)
                    } else if call.choosingScreen {
                        Text("공유할 창이나 화면을 Mac에서 선택하세요.").foregroundStyle(.secondary)
                    } else if call.sharing {
                        Text(call.systemAudio ? "시스템 소리 공유 중 · 마이크 음소거와 별개로 전송됩니다." : "화면만 공유 중 · 공유 종료 후 카메라는 꺼져 있습니다.").foregroundStyle(.secondary)
                    } else if let peer = call.peers.values.first(where: { !$0.active }) {
                        Text("\(peer.name) · \(peer.state.rawValue)").foregroundStyle(.secondary)
                    }
                }.font(.caption)
                controls
            }
        }.foregroundStyle(.white).padding(.horizontal, 22).padding(.vertical, 20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(LinearGradient(colors: [Color(red: 0.10, green: 0.15, blue: 0.24),
                                                Color(red: 0.045, green: 0.07, blue: 0.12)],
                                       startPoint: .topLeading, endPoint: .bottomTrailing))
            .environment(\.colorScheme, .dark)
    }

    private var summary: some View {
        VStack(spacing: 18) {
            Image(systemName: "phone.down.fill").font(.system(size: 34)).foregroundStyle(.red)
            Text(call.status).font(.title3.weight(.medium)).multilineTextAlignment(.center)
            if call.connectedAt != nil { Text(call.elapsed).monospacedDigit().foregroundStyle(.secondary) }
            if call.start.type == "CALL" || call.connectedAt != nil {
                Button("다시 걸기", systemImage: "phone.fill") { calls.redial() }.controlSize(.large)
            }
            Button("채팅으로 돌아가기") { calls.hangUp() }
                .controlSize(.large).buttonStyle(.borderedProminent)
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var stage: some View {
        GeometryReader { proxy in
            let people = participants
            let selected = people.first(where: { $0.id == focus })
            let height = proxy.size.height
            ZStack(alignment: .bottomTrailing) {
                if people.count < 2 || selected != nil {
                    tile(selected ?? people.first, large: true)
                        .onTapGesture { focus = nil }
                        .overlay(alignment: .topTrailing) {
                            if selected != nil {
                                Button("모두 보기", systemImage: "square.grid.2x2") { focus = nil }.padding(12)
                            }
                        }
                } else {
                    let columns = people.count > 4 ? 3 : 2
                    let rows = people.count > 2 ? 2 : 1
                    ScrollView {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: columns), spacing: 10) {
                            ForEach(people) { peer in
                                tile(peer, large: false).frame(height: max(110, (height - CGFloat(rows - 1) * 10) / CGFloat(rows)))
                                    .onTapGesture { focus = peer.id }.help("크게 보기")
                            }
                        }
                    }
                }
                if call.video, (call.cameraOn || call.sharing), let track = call.videos[""] {
                    VideoSurface(track: track)
                        .scaleEffect(x: call.sharing ? 1 : -1, y: 1)
                        .frame(width: min(164, height * 0.48), height: min(100, height * 0.29))
                        .background(Color.black)
                        .overlay(alignment: .bottomLeading) {
                            Text(call.sharing ? "내 화면" : "나").font(.caption).padding(5).background(.black.opacity(0.55))
                        }.clipShape(RoundedRectangle(cornerRadius: 10))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(.white.opacity(0.25)))
                        .padding(12)
                }
            }.frame(width: proxy.size.width, height: height)
        }
    }

    private func tile(_ peer: CallPeer?, large: Bool) -> some View {
        let name = peer?.name ?? call.title
        return ZStack {
            RoundedRectangle(cornerRadius: 16).fill(.white.opacity(0.055))
            if let peer, let track = call.videos[peer.id], call.video {
                VideoSurface(track: track).background(.black)
                VStack {
                    Spacer()
                    HStack {
                        Text(name).lineLimit(1).font(.callout.weight(.medium))
                            .padding(.horizontal, 10).padding(.vertical, 5).background(.black.opacity(0.55), in: Capsule())
                        Spacer()
                    }
                }.padding(12)
            } else {
                VStack(spacing: large ? 15 : 9) {
                    Text(String(name.prefix(1))).font(.system(size: large ? 37 : 21, weight: .semibold))
                        .frame(width: large ? 91 : 50, height: large ? 91 : 50)
                        .background(Color.brand.gradient, in: Circle())
                    Text(name).font(large ? .title2.bold() : .headline).lineLimit(1)
                    if let peer, peer.state != .connected {
                        Text(peer.state.rawValue).foregroundStyle(.secondary).font(.caption)
                    }
                }.padding(8)
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipShape(RoundedRectangle(cornerRadius: 16)).contentShape(Rectangle())
    }

    private var controls: some View {
        HStack(alignment: .top, spacing: 13) {
            AudioRouteButton(call: call)
            if !call.listenOnly {
                control(call.micOn ? "음소거" : "마이크 켜기", call.micOn ? "mic.fill" : "mic.slash.fill",
                        active: !call.micOn, action: call.toggleMic).disabled(!call.ready || call.waitingAlone || call.locked)
            }
            control(call.playbackOn ? "소리 끄기" : "소리 켜기", call.playbackOn ? "speaker.wave.2.fill" : "speaker.slash.fill",
                    active: !call.playbackOn, action: call.togglePlayback).disabled(!call.ready)
            if call.video && !call.listenOnly {
                control(call.cameraOn ? "카메라 끄기" : "카메라 켜기", call.cameraOn ? "video.fill" : "video.slash.fill",
                        active: !call.cameraOn) { Task { await call.camera(!call.cameraOn) } }
                    .disabled(!call.ready || call.locked || call.waitingAlone || call.cameraBusy || call.sharing || call.choosingScreen)
                if call.ready && !call.cameras.isEmpty {
                    control("카메라 선택", "arrow.triangle.2.circlepath.camera.fill") { selectCamera = true }
                    .popover(isPresented: $selectCamera, arrowEdge: .bottom) {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("카메라 선택").font(.headline)
                            ForEach(call.cameras) { camera in
                                Button {
                                    selectCamera = false
                                    if !call.cameraOn || call.cameraID != camera.id { Task { await call.camera(true, device: camera.id) } }
                                } label: {
                                    Label(camera.name, systemImage: camera.id == call.cameraID ? "checkmark.circle.fill" : "circle")
                                }.buttonStyle(.plain)
                            }
                        }.padding(16)
                    }
                    .disabled(call.locked || call.waitingAlone || call.cameraBusy || call.sharing || call.choosingScreen)
                }
                control(call.sharing ? "공유 중지" : call.choosingScreen ? "선택 취소" : "화면 공유",
                        "rectangle.on.rectangle", active: call.sharing || call.choosingScreen, action: call.toggleShare)
                    .disabled(call.locked || (!call.connected && !call.sharing && !call.choosingScreen) || call.cameraBusy)
                    .help("창이나 화면을 선택합니다. 공유를 마치면 카메라가 꺼집니다.")
            }
            control("통화 종료", "phone.down.fill", destructive: true, action: calls.hangUp)
        }.buttonStyle(.plain)
    }

    private func control(_ name: String, _ icon: String, active: Bool = false, destructive: Bool = false,
                         action: @escaping () -> Void) -> some View {
        Button(action: action) { symbol(name, icon, active: active, destructive: destructive) }.help(name)
    }

    private func symbol(_ name: String, _ icon: String, active: Bool = false, destructive: Bool = false) -> some View {
        VStack(spacing: 7) {
            Image(systemName: icon).font(.system(size: 19, weight: .medium))
                .frame(width: 46, height: 46).foregroundStyle(active ? .black : .white)
                .background(destructive ? Color.red : active ? Color.white : Color.white.opacity(0.14), in: Circle())
            Text(name).font(.caption).lineLimit(1)
        }.frame(width: 68)
    }
}

private struct CallQualityControl: View {
    let call: CallSession
    let sample: CallSession.Quality
    @State private var selected: CallSession.Quality?
    @State private var result: String?

    var body: some View {
        HStack {
            Text("왕복 \(sample.rttMs)ms · 손실 \(sample.lossPercent, specifier: "%.1f")%")
            Button(call.savingQuality ? "기록 중…" : "품질 기록") { selected = sample }
                .disabled(call.savingQuality || call.locked)
        }
        .alert("통화 품질을 기록할까요?",
               isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } }),
               presenting: selected) { snapshot in
            Button("취소", role: .cancel) {}
            Button("기록하기") {
                Task {
                    do {
                        try await call.recordQuality(snapshot)
                        result = "통화 품질을 기록했습니다."
                    } catch { result = errorText(error) }
                }
            }
        } message: { snapshot in
            Text("왕복 \(snapshot.rttMs)ms · 손실 \(snapshot.lossPercent, specifier: "%.1f")%\n이 측정값만 서버로 전송해 내 통화 기록에 남깁니다.")
        }
        if let result {
            Text(result).task(id: result) {
                do { try await Task.sleep(for: .seconds(3)) } catch { return }
                self.result = nil
            }
        }
    }
}
