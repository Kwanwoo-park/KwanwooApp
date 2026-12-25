import SwiftUI

@main
struct KwanwooChatApp: App {
    @NSApplicationDelegateAdaptor(DesktopDelegate.self) private var delegate
    var body: some Scene {
        Window("Kwanwoo Chat", id: "chat") {
            RootView()
                .frame(minWidth: 730, minHeight: 500)
                .tint(.brand)
        }
        .windowStyle(.hiddenTitleBar)
        .defaultSize(width: 940, height: 640)
        .commands { CommandGroup(replacing: .newItem) {} }
    }
}

extension Color {
    static let brand = Color(red: 0.16, green: 0.36, blue: 0.88)
    static let surface = Color(nsColor: .textBackgroundColor)
}

struct RootView: View {
    @State private var inbox: Inbox?
    @State private var challenge: AdminChallenge?
    @State private var rememberAdmin = false
    @State private var notice: String?
    @State private var starting = true
    @State private var fallback: OfflineStore?
    @State private var readingOffline = false
    @AppStorage("automaticSignIn") private var automatic = false
    private static let network = Network()
    private static let keychain = KeychainSession()

    var body: some View {
        ZStack {
            if starting {
                ProgressView("로그인 확인 중…")
            } else if let inbox {
                Workspace(inbox: inbox, logout: { logout(inbox) })
                    .onChange(of: inbox.expired) { _, expired in
                        guard expired, self.inbox === inbox else { return }
                        inbox.calls.shutdown()
                        inbox.select(nil)
                        inbox.offline.disable()
                        self.inbox = nil
                        automatic = false
                        Task { try? await inbox.api.forget() }
                        notice = ChatError.expired.localizedDescription
                    }
            } else {
                LoginView(notice: $notice) { email, password, code, remember in
                    let api: ChatAPI
                    do {
                        if let code {
                            api = try await ChatAPI.exchange(code: code, transport: Self.network,
                                                             rememberIn: remember ? Self.keychain : nil)
                        } else {
                            api = try await ChatAPI.login(email: email, password: password, transport: Self.network,
                                                          rememberIn: remember ? Self.keychain : nil)
                        }
                    } catch let pending as AdminChallenge {
                        rememberAdmin = remember
                        challenge = pending
                        return
                    }
                    if automatic && !remember { try? Self.keychain.clear() }
                    automatic = remember
                    await openSession(api)
                }
                .overlay(alignment: .bottomTrailing) {
                    if fallback != nil {
                        Button("오프라인 대화 보기") { readingOffline = true }.padding(16)
                    }
                }
                .sheet(item: $challenge) { pending in
                    AdminLoginSheet(ticket: pending) { code in
                        let api = try await ChatAPI.verifyAdmin(pending, code: code, transport: Self.network,
                                                                rememberIn: rememberAdmin ? Self.keychain : nil)
                        if automatic && !rememberAdmin { try? Self.keychain.clear() }
                        automatic = rememberAdmin
                        challenge = nil
                        await openSession(api)
                    }
                }
                .sheet(isPresented: $readingOffline) { if let fallback { OfflineReader(store: fallback) } }
            }
        }
        .task {
            guard starting else { return }
            defer { starting = false }
            guard automatic else { return }
            do {
                if let api = try await ChatAPI.restore(from: Self.keychain, transport: Self.network) {
                    await openSession(api)
                } else { automatic = false }
            } catch {
                if case ChatError.expired = error { automatic = false }
                if error is URLError, let account = UserDefaults.standard.string(forKey: "offline.last") {
                    fallback = try? await OfflineStore.open(account: account, create: false)
                }
                notice = errorText(error)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in
            inbox?.calls.shutdown()
            inbox?.offline.store?.flush()
        }
        .onDisappear {
            inbox?.offline.store?.flush()
            if let inbox, !inbox.api.remembersLogin { Task { try? await inbox.api.logout() } }
        }
    }

    private func openSession(_ api: ChatAPI) async {
        fallback = nil
        UserDefaults.standard.removeObject(forKey: "offline.last")
        let next = Inbox(api: api, preferences: .standard)
        await next.offline.open(create: false)
        next.calls.restoreHistory()
        inbox = next
    }

    private func logout(_ current: Inbox) {
        current.calls.shutdown()
        current.select(nil)
        current.offline.disable()
        automatic = false
        inbox = nil
        notice = current.offline.problem
        Task {
            if MacAlerts.shared.supported {
                try? await current.api.desktopPush(id: MacAlerts.installation, token: nil)
            }
            do { try await current.api.logout() }
            catch {
                if inbox == nil { notice = "기기에서 로그아웃했습니다. 서버의 세션 종료는 확인하지 못했습니다." }
            }
        }
    }
}

private struct AdminLoginSheet: View {
    let ticket: AdminChallenge
    @State private var useRecovery = false
    private var primary: Bool { ticket.authenticator == true || ticket.emailSent != false }
    private var recovering: Bool { useRecovery || !primary }
    private var normalized: String { code.replacingOccurrences(of: "-", with: "").replacingOccurrences(of: " ", with: "") }
    private var valid: Bool {
        if recovering { return normalized.count == 32 && normalized.allSatisfy { $0.isASCII && $0.isHexDigit } }
        return code.count == 6 && code.allSatisfy { $0.isASCII && $0.isNumber }
    }

    let verify: (String) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var message = ""
    @State private var busy = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(recovering ? "관리자 계정 복구" : (ticket.authenticator == true ? "관리자 인증 앱 확인" : "관리자 이메일 인증")).font(.title2.bold())
            if !primary { Text("인증 메일을 보낼 수 없습니다.") }
            if recovering {
                Text("5분 안에 코드 하나를 입력하세요. 성공하면 기존 로그인이 모두 종료됩니다.")
                SecureField("일회용 복구 코드 32자", text: $code)
            } else {
                Text(ticket.authenticator == true ? "인증 앱에서 Kwanwoo Study의 현재 번호를 입력하세요." :
                     "가입 이메일로 받은 인증번호를 5분 안에 입력하세요.")
                TextField("인증번호 6자리", text: $code).textContentType(.oneTimeCode)
            }
            if ticket.recoveryAvailable == true && primary {
                Button(recovering ? (ticket.authenticator == true ? "인증 앱 사용" : "이메일 인증번호 사용") : "복구 코드 사용") {
                    code = ""
                    message = ""
                    useRecovery.toggle()
                }.buttonStyle(.link)
            }
            if !message.isEmpty { Text(message).foregroundStyle(.red) }
            HStack {
                Button("다시 로그인") { dismiss() }
                Spacer()
                Button(recovering ? "복구하고 로그인" : "인증하기") {
                    busy = true
                    let submitted = normalized
                    code = ""
                    Task {
                        defer { busy = false }
                        do { try await verify(submitted) }
                        catch { message = errorText(error) }
                    }
                }.keyboardShortcut(.defaultAction).disabled(!valid)
            }
        }.padding(24).frame(width: 370).disabled(busy).interactiveDismissDisabled(busy)
    }
}

struct LoginView: View {
    @Binding var notice: String?
    @State private var oauth = SocialLogin()
    let submit: (String, String, String?, Bool) async throws -> Void
    @State private var email = ""
    @State private var password = ""
    @State private var remember = false
    @State private var busy = false
    @FocusState private var focus: Field?
    private enum Field { case email, password }

    var body: some View {
        GeometryReader { bounds in
            HStack(spacing: 0) {
                WelcomeArt()
                    .frame(width: bounds.size.width * 0.43)
                    .ignoresSafeArea()
                VStack(alignment: .leading, spacing: 0) {
                    Text("로그인").font(.system(size: 27, weight: .bold))
                    Text("기존 Kwanwoo 계정으로 로그인하세요.")
                        .font(.body).foregroundStyle(.secondary).padding(.top, 8).padding(.bottom, 18)
                    field("이메일", symbol: "envelope", highlighted: focus == .email) {
                        TextField("이메일 주소", text: $email)
                            .textContentType(.emailAddress)
                            .focused($focus, equals: .email)
                            .onSubmit { focus = .password }
                    }
                    .padding(.bottom, 18)
                    field("비밀번호", symbol: "lock", highlighted: focus == .password) {
                        SecureField("비밀번호 입력", text: $password)
                            .focused($focus, equals: .password)
                            .onSubmit(login)
                    }
                    Toggle("이 Mac에서 자동 로그인", isOn: $remember)
                        .help("갱신 토큰을 이 Mac의 키체인에 보관합니다. 로그아웃하면 삭제됩니다.")
                        .padding(.top, 15)
                    Button(action: login) {
                        HStack {
                            if busy { ProgressView().controlSize(.small).tint(.white) }
                            Text(busy ? "로그인 중…" : "로그인").font(.system(size: 15, weight: .semibold))
                        }
                        .frame(maxWidth: .infinity, minHeight: 45)
                        .foregroundStyle(.white)
                        .background(Color.brand, in: RoundedRectangle(cornerRadius: 11))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 18)
                    .disabled(busy)
                    HStack(spacing: 10) {
                        ForEach(LoginProvider.allCases, id: \.self) { provider in
                            Button {
                                busy = true
                                notice = nil
                                Task {
                                    defer { busy = false }
                                    do {
                                        let code = try await oauth.signIn(provider)
                                        try await submit("", "", code, remember)
                                        password = ""
                                    } catch is CancellationError { }
                                    catch { notice = errorText(error) }
                                }
                            } label: {
                                Text(provider.name + " 로그인").frame(maxWidth: .infinity)
                            }.controlSize(.large)
                        }
                    }.padding(.top, 12)
                    Text(notice ?? " ")
                        .foregroundStyle(.red).font(.callout)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(minHeight: 38, alignment: .topLeading).padding(.top, 12)
                }
                .disabled(busy)
                .frame(maxWidth: 315)
                .padding(.horizontal, 38)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(Color.surface)
        .onAppear { focus = .email }
    }

    private func field(_ title: String, symbol: String, highlighted: Bool,
                       @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(size: 13, weight: .semibold))
            HStack(spacing: 10) {
                Image(systemName: symbol).frame(width: 18).foregroundStyle(.secondary)
                content().textFieldStyle(.plain).font(.system(size: 14)).accessibilityLabel(title)
            }
            .padding(.horizontal, 14).frame(height: 45)
            .background(.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 11))
            .overlay(RoundedRectangle(cornerRadius: 11)
                .stroke(highlighted ? Color.brand : Color.primary.opacity(0.16), lineWidth: highlighted ? 1.6 : 1))
        }
    }

    private func login() {
        guard !busy else { return }
        guard !email.trimmed.isEmpty, !password.isEmpty else {
            notice = "이메일과 비밀번호를 입력해 주세요."
            focus = email.trimmed.isEmpty ? .email : .password
            return
        }
        busy = true
        notice = nil
        Task {
            defer { busy = false }
            do {
                try await submit(email, password, nil, remember)
                password = ""
            } catch {
                notice = errorText(error)
                focus = .password
            }
        }
    }
}

private struct WelcomeArt: View {
    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.12, green: 0.24, blue: 0.74), .brand,
                                    Color(red: 0.22, green: 0.55, blue: 0.97)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            GeometryReader { proxy in
                let width = proxy.size.width
                ForEach(0..<4, id: \.self) { index in
                    Circle().stroke(.white.opacity(0.14), lineWidth: 1)
                        .frame(width: width * (1.45 + Double(index) * 0.26))
                        .position(x: width * 0.08, y: proxy.size.height * 1.17)
                }
                Circle().fill(.white.opacity(0.055))
                    .frame(width: width * 1.2)
                    .position(x: width * 0.85, y: 0)
            }
            VStack(spacing: 26) {
                ZStack {
                    Image(systemName: "bubble.right.fill")
                        .font(.system(size: 86)).foregroundStyle(.white.opacity(0.36)).offset(x: 27, y: -17)
                    Image(systemName: "ellipsis.bubble.fill")
                        .symbolRenderingMode(.palette).foregroundStyle(Color.brand, .white)
                        .font(.system(size: 98)).offset(x: -18, y: 8)
                        .shadow(color: .black.opacity(0.10), radius: 9, y: 6)
                }
                .accessibilityHidden(true)
                Text("Kwanwoo Chat").font(.system(size: 30, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
            }
        }
        .clipped()
    }
}
