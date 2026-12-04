import Foundation
import CryptoKit

/// Shared with the WebExtension and JVM fixtures. It never reads or changes a browser jar.
enum BrowserLoginEnvelope {
    enum Service: String, Codable {
        case youtube, instagram
        var domains: Set<String> {
            self == .youtube ? ["youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com"] : ["instagram.com", "www.instagram.com"]
        }
        var names: Set<String> {
            self == .youtube ? ["SID", "HSID", "SSID", "APISID", "SAPISID", "LOGIN_INFO", "SIDCC",
                "__Secure-1PSID", "__Secure-3PSID", "__Secure-1PAPISID", "__Secure-3PAPISID", "__Secure-1PSIDTS", "__Secure-3PSIDTS",
                "__Secure-1PSIDCC", "__Secure-3PSIDCC", "YSC", "PREF", "VISITOR_INFO1_LIVE", "CONSENT", "SOCS", "__Secure-YEC"] :
                ["sessionid", "csrftoken", "ds_user_id", "mid", "ig_did", "ig_nrcb", "rur", "datr", "wd"]
        }
    }
    enum Destination: String, Codable { case music, video }
    struct Ticket: Codable {
        let key: String
        let state: String
        let service: Service
        let destination: Destination
        let expires: Int
        var connectionURL: URL {
            // URL fragments are not included in HTTP requests to this static page.
            URL(string: "https://lowshot31.github.io/quietscroll-music/connect/#v=1&service=\(service.rawValue)&state=\(state)&key=\(key)&expires=\(expires)")!
        }
    }
    struct Cookie: Codable {
        let name: String
        let value: String
        let domain: String
        let path: String
        let secure: Bool
        let httpOnly: Bool
        let hostOnly: Bool
        let expirationDate: Double?

        func nativeCookie() throws -> HTTPCookie {
            guard let origin = URL(string: "https://\(domain.hasPrefix(".") ? String(domain.dropFirst()) : domain)/") else { throw Invalid.connection }
            var header = "\(name)=\(value); Path=/"
            if !hostOnly { header += "; Domain=\(domain)" }
            if secure { header += "; Secure" }
            if httpOnly { header += "; HttpOnly" }
            if let expirationDate {
                let formatter = DateFormatter()
                formatter.locale = Locale(identifier: "en_US_POSIX")
                formatter.timeZone = TimeZone(secondsFromGMT: 0)
                formatter.dateFormat = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
                header += "; Expires=\(formatter.string(from: Date(timeIntervalSince1970: expirationDate)))"
            }
            guard let parsed = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": header], for: origin).first,
                  parsed.name == name, parsed.value == value else { throw Invalid.connection }
            return parsed
        }
    }
    private struct Payload: Codable { let v: Int; let service: Service; let created: Int; let cookies: [Cookie] }
    enum Invalid: Error { case connection }
    static func base64(_ bytes: Data) -> String {
        bytes.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
    private static func bytes(_ text: String) throws -> Data {
        guard text.range(of: "^[A-Za-z0-9_-]+$", options: .regularExpression) != nil else { throw Invalid.connection }
        var normal = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        normal += String(repeating: "=", count: (4 - normal.count % 4) % 4)
        guard let data = Data(base64Encoded: normal) else { throw Invalid.connection }
        return data
    }
    static func decodeKey(_ text: String) -> Data? {
        guard let decoded = try? bytes(text), decoded.count == 32 else { return nil }
        return decoded
    }
    static func decrypt(_ url: URL, ticket: Ticket, now: Int) throws -> [Cookie] {
        guard url.absoluteString.utf8.count <= 65536, ticket.expires > now, ticket.expires <= now + 300,
              url.scheme == "voryve", url.host == "browser-login", url.port == nil, url.user == nil, url.password == nil,
              url.path.isEmpty, url.fragment == nil,
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              items.count == 3, Set(items.map(\.name)) == ["v", "state", "payload"] else { throw Invalid.connection }
        let query = Dictionary(uniqueKeysWithValues: items.map { ($0.name, $0.value ?? "") })
        guard query["v"] == "1", query["state"] == ticket.state,
              try bytes(ticket.key).count == 32, try bytes(ticket.state).count == 24 else { throw Invalid.connection }
        let combined = try bytes(query["payload"] ?? "")
        guard (29...48000).contains(combined.count) else { throw Invalid.connection }
        let aad = Data("voryve-browser-login:1:\(ticket.state):\(ticket.service.rawValue)".utf8)
        let plain = try AES.GCM.open(AES.GCM.SealedBox(combined: combined), using: SymmetricKey(data: bytes(ticket.key)), authenticating: aad)
        guard plain.count <= 32768 else { throw Invalid.connection }
        let payload = try JSONDecoder().decode(Payload.self, from: plain)
        guard payload.v == 1, payload.service == ticket.service, payload.created >= ticket.expires - 300,
              payload.created <= now + 15, (1...64).contains(payload.cookies.count) else { throw Invalid.connection }
        var seen = Set<String>()
        for c in payload.cookies {
            let domain = c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain
            guard ticket.service.domains.contains(domain), ticket.service.names.contains(c.name), c.path == "/",
                  !c.value.isEmpty, c.value.utf8.count <= 8192, c.value.utf8.allSatisfy({ (33...126).contains($0) && $0 != 59 }),
                  !c.name.hasPrefix("__Secure-") || c.secure,
                  c.expirationDate == nil || c.expirationDate!.isFinite && c.expirationDate! > Double(now),
                  seen.insert("\(c.name)|\(c.domain)|\(c.path)").inserted else { throw Invalid.connection }
        }
        let required: Set<String> = ticket.service == .youtube ? ["SAPISID", "__Secure-1PAPISID", "__Secure-3PAPISID"] : ["sessionid"]
        guard payload.cookies.contains(where: { required.contains($0.name) }) else { throw Invalid.connection }
        return payload.cookies
    }
}
