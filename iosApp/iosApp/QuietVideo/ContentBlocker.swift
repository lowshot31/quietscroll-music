import Foundation
import WebKit

@MainActor
final class ContentBlocker {
    static let shared = ContentBlocker()
    private var cached: WKContentRuleList?
    private var waiters: [(Result<WKContentRuleList, Error>) -> Void] = []

    func prepare(completion: @escaping (Result<WKContentRuleList, Error>) -> Void) {
        if let cached { completion(.success(cached)); return }
        waiters.append(completion)
        guard waiters.count == 1 else { return }
        do {
            guard let path = Bundle.main.url(forResource: "content-blockers", withExtension: "json") else {
                throw NSError(domain: "QuietScroll", code: 1, userInfo: [NSLocalizedDescriptionKey: "광고 차단 규칙 파일이 없습니다"])
            }
            let rules = try String(contentsOf: path, encoding: .utf8)
            WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "QuietScroll-v0.4", encodedContentRuleList: rules) { [weak self] list, error in
                DispatchQueue.main.async {
                    guard let self else { return }
                    let result: Result<WKContentRuleList, Error>
                    if let list { self.cached = list; result = .success(list) }
                    else { result = .failure(error ?? NSError(domain: "QuietScroll", code: 2)) }
                    let callbacks = self.waiters
                    self.waiters = []
                    callbacks.forEach { $0(result) }
                }
            }
        } catch {
            let callbacks = waiters
            waiters = []
            callbacks.forEach { $0(.failure(error)) }
        }
    }
}
