import UIKit

/// Buttons for each endpoint, a POST form, the request status, parsed results as cards and raw JSON.
/// Network calls run on URLSession's background threads; every UI update happens on the main actor.
@MainActor
final class NetworkViewController: UIViewController {

    private let api = JSONPlaceholderAPI()
    private let statusLabel = UILabel()
    private let spinner = UIActivityIndicatorView(style: .medium)
    private let cards = UIStackView()
    private let rawLabel = UILabel()
    private let titleField = UITextField()
    private let bodyField = UITextField()
    private var buttons: [UIButton] = []

    override func viewDidLoad() {
        super.viewDidLoad()
        title = "Network Layer"
        view.backgroundColor = .systemBackground

        titleField.text = "Hello from iOS"
        titleField.placeholder = "Title"
        titleField.borderStyle = .roundedRect
        titleField.accessibilityIdentifier = "titleField"
        bodyField.text = "Created with URLSession and Codable"
        bodyField.placeholder = "Body"
        bodyField.borderStyle = .roundedRect

        statusLabel.numberOfLines = 0
        statusLabel.font = .monospacedSystemFont(ofSize: 12, weight: .regular)
        statusLabel.accessibilityIdentifier = "status"
        statusLabel.text = "Tap a request above."
        cards.axis = .vertical
        cards.spacing = 8
        rawLabel.numberOfLines = 0
        rawLabel.font = .monospacedSystemFont(ofSize: 10, weight: .regular)
        rawLabel.textColor = .secondaryLabel

        let stack = UIStackView(arrangedSubviews: [
            small("Dummy API: \(JSONPlaceholderAPI.baseURL.absoluteString)"),
            small("URLSession + Codable · network on background threads, UI on the main actor"),
            header("GET"),
            button("GET /posts?_limit=10", "getPosts") { [weak self] in self?.run("GET /posts", items: { try await $0.posts(limit: 10) }) { posts in posts.map { ("#\($0.id) \($0.title)", $0.body) } } },
            button("GET /posts/1", "getPost") { [weak self] in self?.run("GET /posts/1", items: { try await $0.post(id: 1) }) { p in [("#\(p.id) \(p.title)", p.body + "\n\nuserId: \(p.userId)")] } },
            button("GET /users", "getUsers") { [weak self] in self?.run("GET /users", items: { try await $0.users() }) { users in users.map { u in ("\(u.name) (@\(u.username))", "\(u.email) · \(u.phone)\n\(u.address.street), \(u.address.city) \(u.address.zipcode)\n🏢 \(u.company.name): “\(u.company.catchPhrase)”") } } },
            button("GET /posts/99999 (does not exist → 404)", "getMissing") { [weak self] in self?.run("GET /posts/99999", items: { try await $0.post(id: 99_999) }) { p in [("#\(p.id) \(p.title)", p.body)] } },
            header("POST"), titleField, bodyField,
            button("POST /posts (JSON body)", "post") { [weak self] in self?.createPost() },
            header("Response"), spinner, statusLabel, cards,
            header("Raw JSON"), rawLabel
        ])
        stack.axis = .vertical
        stack.spacing = 8
        stack.translatesAutoresizingMaskIntoConstraints = false
        let scroll = UIScrollView()
        scroll.accessibilityIdentifier = "scroll"
        scroll.keyboardDismissMode = .onDrag
        scroll.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(scroll)
        scroll.addSubview(stack)
        NSLayoutConstraint.activate([
            scroll.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            scroll.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            scroll.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            scroll.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            stack.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor, constant: 8),
            stack.leadingAnchor.constraint(equalTo: scroll.frameLayoutGuide.leadingAnchor, constant: 14),
            stack.trailingAnchor.constraint(equalTo: scroll.frameLayoutGuide.trailingAnchor, constant: -14),
            stack.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor, constant: -24)
        ])
    }

    // MARK: Requests

    private func createPost() {
        let new = NewPost(userId: 1, title: titleField.text ?? "", body: bodyField.text ?? "")
        view.endEditing(true)
        run("POST /posts", items: { try await $0.createPost(new) }) { p in
            [("Created: id \(p.id)", "title: \(p.title)\nbody: \(p.body)\nuserId: \(p.userId)")]
        }
    }

    /// Runs one API call and renders it. `items` performs the call; `render` turns the model into cards.
    private func run<T>(_ endpoint: String,
                        items call: @escaping (JSONPlaceholderAPI) async throws -> (T, HTTPResponse),
                        render: @escaping (T) -> [(String, String)]) {
        setLoading(endpoint)
        Task { @MainActor in
            do {
                let (value, response) = try await call(api)        // suspends; I/O happens off the main thread
                let rows = render(value)
                show(endpoint, response: response, rows: rows, error: nil)
            } catch let error as APIError {
                switch error {
                case .http(let r), .decoding(_, let r): show(endpoint, response: r, rows: [], error: error)
                default: show(endpoint, response: nil, rows: [], error: error)
                }
            } catch {
                show(endpoint, response: nil, rows: [], error: .transport(URLError(.unknown)))
            }
        }
    }

    // MARK: Rendering (main actor)

    private func setLoading(_ what: String) {
        buttons.forEach { $0.isEnabled = false }
        spinner.startAnimating()
        statusLabel.text = "Sending: \(what)…"
        statusLabel.accessibilityLabel = statusLabel.text
        cards.arrangedSubviews.forEach { $0.removeFromSuperview() }
        rawLabel.text = ""
    }

    private func show(_ endpoint: String, response: HTTPResponse?, rows: [(String, String)], error: APIError?) {
        spinner.stopAnimating()
        buttons.forEach { $0.isEnabled = true }
        let thread = Thread.isMainThread ? "main" : "background"
        var text: String
        if let r = response {
            text = "\(r.request.method.rawValue) \(r.request.url.absoluteString)\n→ HTTP \(r.statusCode) · \(r.durationMs) ms · \(r.body.count) bytes · \(r.headers["Content-Type"] ?? "")"
        } else {
            text = endpoint
        }
        if let error {
            text = "❌ \(error.kind.uppercased()) error\n" + text + "\n" + (error.errorDescription ?? "")
            statusLabel.textColor = .systemRed
        } else {
            text = "✅ " + text + "\nParsed \(rows.count) item(s) · UI updated on '\(thread)' thread"
            statusLabel.textColor = .systemGreen
        }
        // Machine-readable line for the UI test
        text += "\n[call|endpoint=\(endpoint)|code=\(response?.statusCode ?? 0)|items=\(rows.count)|error=\(error?.kind ?? "none")|first=\(rows.first?.0 ?? "")|thread=\(thread)]"
        statusLabel.text = text
        statusLabel.accessibilityLabel = text
        for (title, subtitle) in rows { cards.addArrangedSubview(card(title, subtitle)) }
        rawLabel.text = response.map { String(prettyJSON($0.body).prefix(3_000)) } ?? ""
    }

    // MARK: Small view helpers

    private func small(_ s: String) -> UILabel {
        let l = UILabel(); l.text = s; l.numberOfLines = 0; l.font = .preferredFont(forTextStyle: .caption2); l.textColor = .secondaryLabel; return l
    }
    private func header(_ s: String) -> UILabel { let l = UILabel(); l.text = s; l.font = .boldSystemFont(ofSize: 16); return l }

    private func button(_ title: String, _ id: String, _ action: @escaping () -> Void) -> UIButton {
        var c = UIButton.Configuration.tinted(); c.title = title
        let b = UIButton(configuration: c)
        b.accessibilityIdentifier = id
        b.addAction(UIAction { _ in action() }, for: .touchUpInside)
        buttons.append(b)
        return b
    }

    private func card(_ title: String, _ subtitle: String) -> UIView {
        let t = UILabel(); t.text = title; t.font = .boldSystemFont(ofSize: 14); t.numberOfLines = 0; t.textColor = .systemBlue
        let s = UILabel(); s.text = subtitle; s.font = .systemFont(ofSize: 12); s.numberOfLines = 0; s.textColor = .secondaryLabel
        let v = UIStackView(arrangedSubviews: [t, s]); v.axis = .vertical; v.spacing = 4
        v.isLayoutMarginsRelativeArrangement = true
        v.layoutMargins = UIEdgeInsets(top: 10, left: 12, bottom: 10, right: 12)
        v.backgroundColor = .secondarySystemBackground
        v.layer.cornerRadius = 12
        return v
    }
}
