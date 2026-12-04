import Foundation
import Darwin

/// One host request, shared with this app's Safari extension. Never stores the AES key.
struct BrowserLoginMailbox {
    struct Request: Codable, Equatable {
        let state: String
        let service: String
        let expires: Int
        let keyDigest: String
        func validate(now: Int) throws {
            guard ["youtube", "instagram"].contains(service), expires > now, expires <= now + 300,
                  state.range(of: "^[A-Za-z0-9_-]{32}$", options: .regularExpression) != nil,
                  keyDigest.range(of: "^[a-f0-9]{64}$", options: .regularExpression) != nil else { throw Failure.invalid }
        }
    }
    struct Result: Codable { let request: Request; let payload: String }
    enum Failure: Error { case unavailable, invalid }
    let directory: URL

    static func current() throws -> Self {
        let bundle = Bundle.main
        let host = bundle.bundleURL.pathExtension == "appex"
            ? Bundle(url: bundle.bundleURL.deletingLastPathComponent().deletingLastPathComponent()) ?? bundle : bundle
        let configured = host.object(forInfoDictionaryKey: "LayaAppGroup") as? String ?? "group.com.personal.quietscroll"
        guard let extensionBundle = Bundle(url: host.bundleURL.appendingPathComponent("PlugIns/VoryveBrowserExtension.appex")) else { throw Failure.unavailable }
        func groups(_ bundle: Bundle) -> [String] {
            // Reuse the existing tested Mach-O entitlement parser: SideStore may rename groups.
            SignedApplicationGroups.read(bundle) ?? (bundle.object(forInfoDictionaryKey: "ALTAppGroups") as? [String]) ?? [configured]
        }
        for group in candidateGroups(host: groups(host), extensionGroups: groups(extensionBundle), preferred: configured) {
            if let root = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) {
                return Self(directory: root.appendingPathComponent("voryve-browser-connection", isDirectory: true))
            }
        }
        throw Failure.unavailable
    }

    static func candidateGroups(host: [String], extensionGroups: [String], preferred: String) -> [String] {
        let shared = Set(host).intersection(extensionGroups).filter { !$0.isEmpty }
        return shared.contains(preferred) ? [preferred] + shared.filter { $0 != preferred }.sorted() : shared.sorted()
    }

    private func locked<T>(_ operation: () throws -> T) throws -> T {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let descriptor = Darwin.open(directory.appendingPathComponent("lock").path, O_CREAT | O_RDWR, S_IRUSR | S_IWUSR)
        guard descriptor >= 0 else { throw Failure.unavailable }
        defer { Darwin.close(descriptor) }
        guard flock(descriptor, LOCK_EX) == 0 else { throw Failure.unavailable }
        defer { flock(descriptor, LOCK_UN) }
        return try operation()
    }
    private func file(_ name: String) -> URL { directory.appendingPathComponent(name + ".json") }
    private func write<T: Encodable>(_ value: T, name: String) throws {
        var options: Data.WritingOptions = [.atomic]
        #if os(iOS)
        options.insert(.completeFileProtection)
        #endif
        try JSONEncoder().encode(value).write(to: file(name), options: options)
    }
    private func remove(_ name: String) throws {
        if FileManager.default.fileExists(atPath: file(name).path) { try FileManager.default.removeItem(at: file(name)) }
    }
    private func check(_ request: Request, now: Int) throws {
        try request.validate(now: now)
        let pending = try JSONDecoder().decode(Request.self, from: Data(contentsOf: file("request")))
        guard pending == request else { throw Failure.invalid }
    }
    func begin(_ request: Request, now: Int) throws {
        try request.validate(now: now)
        try locked { try remove("result"); try write(request, name: "request") }
    }
    func verify(_ request: Request, now: Int) throws { try locked { try check(request, now: now) } }
    func deliver(_ request: Request, payload: String, now: Int) throws {
        guard (40...64000).contains(payload.utf8.count),
              payload.range(of: "^[A-Za-z0-9_-]+$", options: .regularExpression) != nil else { throw Failure.invalid }
        try locked {
            try check(request, now: now)
            try write(Result(request: request, payload: payload), name: "result")
            try remove("request") // One delivery; replacements/cancellation share this lock.
        }
    }
    func take(_ request: Request, now: Int) throws -> Result? {
        try locked {
            guard FileManager.default.fileExists(atPath: file("result").path) else { return nil }
            let result = try JSONDecoder().decode(Result.self, from: Data(contentsOf: file("result")))
            try request.validate(now: now)
            guard result.request == request else { throw Failure.invalid }
            try remove("result")
            return result
        }
    }
    func cancel() throws { try locked { try remove("request"); try remove("result") } }
}
