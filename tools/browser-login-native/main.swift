import Foundation

func rejects(_ operation: () throws -> Void) {
    do { try operation(); fatalError("Invalid connection unexpectedly accepted") } catch {}
}
let fixture = try JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))) as! [String: Any]
let pair = fixture["pair"] as! [String: Any], now = fixture["now"] as! Int
let ticket = BrowserLoginEnvelope.Ticket(key: pair["key"] as! String, state: pair["state"] as! String, service: .youtube, destination: .music, expires: pair["expires"] as! Int)
let callback = URL(string: fixture["callback"] as! String)!
let cookies = try BrowserLoginEnvelope.decrypt(callback, ticket: ticket, now: now)
precondition(cookies.count == 1 && cookies[0].value == "synthetic-test-only-not-an-account")
let native = try cookies[0].nativeCookie()
precondition(native.domain == ".youtube.com" && native.value == cookies[0].value)
rejects { _ = try BrowserLoginEnvelope.decrypt(callback, ticket: ticket, now: ticket.expires) }
rejects { _ = try BrowserLoginEnvelope.decrypt(URL(string: callback.absoluteString + "&v=1")!, ticket: ticket, now: now) }
for bad in fixture["badCallbacks"] as! [String] { rejects { _ = try BrowserLoginEnvelope.decrypt(URL(string: bad)!, ticket: ticket, now: now) } }
precondition(BrowserLoginMailbox.candidateGroups(host: ["group.renamed", "group.host-only"], extensionGroups: ["group.renamed"], preferred: "group.original") == ["group.renamed"])
precondition(BrowserLoginMailbox.candidateGroups(host: ["group.host-only"], extensionGroups: ["group.extension-only"], preferred: "group.original").isEmpty)
let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
defer { try? FileManager.default.removeItem(at: directory) }
let mailbox = BrowserLoginMailbox(directory: directory)
let request = BrowserLoginMailbox.Request(state: ticket.state, service: "youtube", expires: ticket.expires, keyDigest: String(repeating: "a", count: 64))
let forged = BrowserLoginMailbox.Request(state: request.state, service: request.service, expires: request.expires, keyDigest: String(repeating: "b", count: 64))
let payload = URLComponents(url: callback, resolvingAgainstBaseURL: false)!.queryItems!.first { $0.name == "payload" }!.value!
try mailbox.begin(request, now: now)
rejects { try mailbox.verify(forged, now: now) }
rejects { try mailbox.deliver(forged, payload: payload, now: now) }
try mailbox.verify(request, now: now)
try mailbox.deliver(request, payload: payload, now: now)
rejects { try mailbox.deliver(request, payload: payload, now: now) }
let first = try mailbox.take(request, now: now)
precondition(first?.payload == payload)
let second = try mailbox.take(request, now: now)
precondition(second == nil)
try mailbox.begin(request, now: now)
try mailbox.cancel()
rejects { try mailbox.verify(request, now: now) }
try mailbox.begin(request, now: now)
rejects { try mailbox.verify(request, now: request.expires) }
try mailbox.begin(forged, now: now)
rejects { try mailbox.verify(request, now: now) }
print("Swift WebCrypto interoperability, cookie conversion, authenticated malformed payload rejection, host proof, one-time delivery, cancellation, replacement and expiry passed. Synthetic sessions only.")
