import Foundation
import WebKit

@MainActor
enum PlayerScripts {
    static let world = WKContentWorld.world(name: "QuietScroll")

    // The ad filter must see YouTube's JS objects. Native playback messages stay isolated.
    static func install(on controller: WKUserContentController, adBlock: Bool) throws {
        var scripts = [WKUserScript]()
        let adSource = try source("youtube-adblock")
        let enabled = adBlock ? "true" : "false"
        scripts.append(WKUserScript(source: "globalThis.__quietAdBlockEnabled=\(enabled);\n" + adSource,
                                    injectionTime: .atDocumentStart, forMainFrameOnly: true, in: .page))
        for name in ["player-core", "site-adapters", "player-bridge"] {
            scripts.append(WKUserScript(source: try source(name), injectionTime: .atDocumentEnd,
                                        forMainFrameOnly: true, in: world))
        }
        // Resolve every resource before replacing the current scripts.
        controller.removeAllUserScripts()
        scripts.forEach(controller.addUserScript)
    }

    static func source(_ name: String) throws -> String {
        guard let path = Bundle.main.url(forResource: name, withExtension: "js") else {
            throw NSError(domain: "QuietScroll", code: 3,
                          userInfo: [NSLocalizedDescriptionKey: "재생 제어 파일이 없습니다: \(name)"])
        }
        return try String(contentsOf: path, encoding: .utf8)
    }
}
