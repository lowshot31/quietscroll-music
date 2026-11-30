import Combine
import CryptoKit
import Foundation
import LayaKit
import Security
import UIKit
import WebKit

@MainActor
final class BrowserLogin: ObservableObject {
    static let shared = BrowserLogin()
    @Published private(set) var importedService: BrowserLoginEnvelope.Service?
    @Published private(set) var revision = 0
    private let keychainService = "com.personal.quietscroll.browser-connection"
    private var applying = false
    private var lastConsumedState: String?

    private var keychainQuery: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: keychainService, kSecAttrAccount as String: "pending"]
    }
    @discardableResult private func clear() -> Bool {
        let status=SecItemDelete(keychainQuery as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }
    func cancel() {
        if !applying { clear(); try? BrowserLoginMailbox.current().cancel() }
    }
    private func request(_ ticket: BrowserLoginEnvelope.Ticket) throws -> BrowserLoginMailbox.Request {
        guard let key = BrowserLoginEnvelope.decodeKey(ticket.key) else { throw BrowserLoginEnvelope.Invalid.connection }
        let digest = SHA256.hash(data: key).map { String(format: "%02x", $0) }.joined()
        return .init(state: ticket.state, service: ticket.service.rawValue, expires: ticket.expires, keyDigest: digest)
    }
    private func save(_ ticket: BrowserLoginEnvelope.Ticket) throws {
        guard clear() else { throw BrowserLoginEnvelope.Invalid.connection }
        var query = keychainQuery
        query[kSecValueData as String] = try JSONEncoder().encode(ticket)
        query[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        guard SecItemAdd(query as CFDictionary, nil) == errSecSuccess else { throw BrowserLoginEnvelope.Invalid.connection }
    }
    private func load() throws -> BrowserLoginEnvelope.Ticket {
        var query = keychainQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess, let data = result as? Data else { throw BrowserLoginEnvelope.Invalid.connection }
        return try JSONDecoder().decode(BrowserLoginEnvelope.Ticket.self, from: data)
    }
    private func random(_ count: Int) throws -> Data {
        var data = Data(count: count)
        let status = data.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, count, $0.baseAddress!) }
        guard status == errSecSuccess else { throw BrowserLoginEnvelope.Invalid.connection }
        return data
    }
    func begin(service: String, destination: String) {
        guard #available(iOS 18.0, *) else {
            IosBrowserConnection.shared.failed(message: "브라우저 연결은 iOS 18 이상에서 사용할 수 있어요. 이 기기에서는 앱 안에서 로그인해 주세요.")
            return
        }
        guard !applying, !YTMUWGSettingEnabled(), let service = BrowserLoginEnvelope.Service(rawValue: service),
              let destination = BrowserLoginEnvelope.Destination(rawValue: destination) else {
            IosBrowserConnection.shared.failed(message: "현재 연결에서는 앱 안에서 로그인해 주세요. 외부 브라우저에는 앱 전용 프록시가 적용되지 않아요.")
            return
        }
        do {
            let ticket = BrowserLoginEnvelope.Ticket(key: BrowserLoginEnvelope.base64(try random(32)), state: BrowserLoginEnvelope.base64(try random(24)),
                service: service, destination: destination, expires: Int(Date().timeIntervalSince1970) + 300)
            try save(ticket)
            do {
                try BrowserLoginMailbox.current().begin(try request(ticket), now: Int(Date().timeIntervalSince1970))
            } catch { clear(); throw error }
            UIApplication.shared.open(ticket.connectionURL, options: [:]) { opened in
                if !opened { IosBrowserConnection.shared.failed(message: "기본 브라우저를 열 수 없어요.") }
            }
        } catch { IosBrowserConnection.shared.failed(message: "브라우저 연결을 시작할 수 없어요. 앱 안에서 로그인하거나 다시 시도해 주세요.") }
    }
    nonisolated static func accepts(_ url: URL) -> Bool {
        url.scheme == "voryve" && ["browser-login", "browser-login-help"].contains(url.host ?? "")
    }
    func receive(_ url: URL) async {
        if url.host == "browser-login-help" { return }
        guard url.scheme == "voryve", url.host == "browser-login", url.path.isEmpty,
              url.port == nil, url.user == nil, url.password == nil, url.fragment == nil,
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              items.count == 2, Set(items.map(\.name)) == ["v", "state"],
              items.first(where: { $0.name == "v" })?.value == "1",
              let state = items.first(where: { $0.name == "state" })?.value else { return }
        if state == lastConsumedState { return }
        // Safari's URL only wakes the host. Session data is fetched from our own App Group.
        await resume(expectedState: state)
    }
    func resume(expectedState: String? = nil) async {
        guard !applying else { return }
        applying = true
        defer { applying = false }
        do {
            guard let ticket = try? load() else { return }
            if let expectedState, expectedState != ticket.state { throw BrowserLoginEnvelope.Invalid.connection }
            let now = Int(Date().timeIntervalSince1970)
            guard let result = try BrowserLoginMailbox.current().take(try request(ticket), now: now) else { return }
            let internalURL = URL(string: "voryve://browser-login?v=1&state=\(ticket.state)&payload=\(result.payload)")!
            let imported = try BrowserLoginEnvelope.decrypt(internalURL, ticket: ticket, now: now)
            // Construct every native cookie before changing the existing service session.
            let native = try imported.map { try $0.nativeCookie() }
            guard clear() else { throw BrowserLoginEnvelope.Invalid.connection } // Consume before asynchronous writes.
            lastConsumedState = ticket.state
            let store = WKWebsiteDataStore.default().httpCookieStore
            let existing: [HTTPCookie] = await withCheckedContinuation { c in store.getAllCookies { c.resume(returning: $0) } }
            for cookie in existing where ticket.service.domains.contains(cookie.domain.hasPrefix(".") ? String(cookie.domain.dropFirst()) : cookie.domain) && ticket.service.names.contains(cookie.name) {
                await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in store.delete(cookie) { c.resume() } }
            }
            for cookie in native { await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in store.setCookie(cookie) { c.resume() } } }
            importedService = ticket.service
            revision += 1
            IosBrowserConnection.shared.imported(service: ticket.service.rawValue, destination: ticket.destination.rawValue)
        } catch { IosBrowserConnection.shared.failed(message: "연결 요청이 만료됐거나 정보를 적용하지 못했어요. 앱에서 다시 시작해 주세요.") }
    }
}
