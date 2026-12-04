import Foundation
import SafariServices

final class SafariWebExtensionHandler: NSObject, NSExtensionRequestHandling {
    func beginRequest(with context: NSExtensionContext) {
        var ok = false
        do {
            guard let item = context.inputItems.first as? NSExtensionItem,
                  let message = item.userInfo?[SFExtensionMessageKey] as? [String: Any],
                  let action = message["action"] as? String,
                  let request = message["request"] as? [String: Any],
                  ["verify", "deliver"].contains(action) else { throw BrowserLoginMailbox.Failure.invalid }
            let data = try JSONSerialization.data(withJSONObject: request)
            let expected = try JSONDecoder().decode(BrowserLoginMailbox.Request.self, from: data)
            let mailbox = try BrowserLoginMailbox.current(), now = Int(Date().timeIntervalSince1970)
            if action == "verify" { try mailbox.verify(expected, now: now) }
            else {
                guard let payload = message["payload"] as? String else { throw BrowserLoginMailbox.Failure.invalid }
                try mailbox.deliver(expected, payload: payload, now: now)
            }
            ok = true
        } catch { /* Never return ticket, cookie, key or filesystem errors to JavaScript. */ }
        let response = NSExtensionItem()
        response.userInfo = [SFExtensionMessageKey: ["ok": ok]]
        context.completeRequest(returningItems: [response], completionHandler: nil)
    }
}
