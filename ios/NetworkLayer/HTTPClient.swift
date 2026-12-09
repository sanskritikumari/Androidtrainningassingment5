import Foundation

/// The HTTP methods this layer supports.
enum HTTPMethod: String { case get = "GET", post = "POST" }

/// An immutable description of one request, built with `HTTPRequest.Builder`.
struct HTTPRequest {
    let method: HTTPMethod
    let url: URL
    let headers: [String: String]
    let body: Data?

    var urlRequest: URLRequest {
        var r = URLRequest(url: url)
        r.httpMethod = method.rawValue
        headers.forEach { r.setValue($1, forHTTPHeaderField: $0) }
        r.httpBody = body
        return r
    }

    struct Builder {
        private let baseURL: URL
        private var method: HTTPMethod = .get
        private var path = ""
        private var query: [URLQueryItem] = []
        private var headers = ["Accept": "application/json"]
        private var body: Data?

        init(baseURL: URL) { self.baseURL = baseURL }

        func get(_ path: String) -> Builder { var b = self; b.method = .get; b.path = path; return b }

        func post<T: Encodable>(_ path: String, json: T) throws -> Builder {
            var b = self
            b.method = .post
            b.path = path
            b.body = try JSONEncoder().encode(json)
            b.headers["Content-Type"] = "application/json; charset=UTF-8"
            return b
        }

        func query(_ name: String, _ value: CustomStringConvertible) -> Builder {
            var b = self; b.query.append(URLQueryItem(name: name, value: value.description)); return b
        }

        func header(_ name: String, _ value: String) -> Builder { var b = self; b.headers[name] = value; return b }

        func build() -> HTTPRequest {
            var components = URLComponents(url: baseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
            if !query.isEmpty { components.queryItems = query }
            return HTTPRequest(method: method, url: components.url!, headers: headers, body: body)
        }
    }
}

/// What came back: status, headers, the raw body and how long it took.
struct HTTPResponse {
    let request: HTTPRequest
    let statusCode: Int
    let headers: [String: String]
    let body: Data
    let durationMs: Int
    var isSuccessful: Bool { (200..<300).contains(statusCode) }
    var bodyText: String { String(decoding: body, as: UTF8.self) }
}

/// Every way a call can fail, as one enum, so the UI can show a precise message.
enum APIError: LocalizedError {
    case transport(URLError)              // offline, DNS, TLS, refused…
    case timeout
    case http(HTTPResponse)               // non-2xx status code
    case decoding(Error, HTTPResponse)    // the JSON did not match the model

    var errorDescription: String? {
        switch self {
        case .transport(let e): return "Network error: \(e.code.rawValue) \(e.localizedDescription)"
        case .timeout: return "The request timed out"
        case .http(let r): return "HTTP \(r.statusCode) for \(r.request.method.rawValue) \(r.request.url.absoluteString)"
        case .decoding(let e, _): return "Could not decode JSON: \(e)"
        }
    }

    var kind: String {
        switch self {
        case .transport: return "transport"
        case .timeout: return "timeout"
        case .http: return "http"
        case .decoding: return "decoding"
        }
    }
}

/// Minimal client on URLSession (built in). Network I/O runs on URLSession's own background
/// threads; `send` suspends without blocking the caller.
final class NetworkClient {
    let session: URLSession

    init(session: URLSession = NetworkClient.makeDefaultSession()) { self.session = session }

    static func makeDefaultSession() -> URLSession {
        let config = URLSessionConfiguration.ephemeral          // no disk cache or cookies
        config.timeoutIntervalForRequest = 15
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config)
    }

    /// Sends the request and returns the raw response (any status code).
    func send(_ request: HTTPRequest) async throws -> HTTPResponse {
        let start = DispatchTime.now().uptimeNanoseconds
        do {
            let (data, response) = try await session.data(for: request.urlRequest)
            let http = response as! HTTPURLResponse
            var headers: [String: String] = [:]
            for (k, v) in http.allHeaderFields { headers["\(k)"] = "\(v)" }
            return HTTPResponse(request: request, statusCode: http.statusCode, headers: headers, body: data,
                                durationMs: Int((DispatchTime.now().uptimeNanoseconds - start) / 1_000_000))
        } catch let e as URLError where e.code == .timedOut {
            throw APIError.timeout
        } catch let e as URLError {
            throw APIError.transport(e)
        }
    }

    /// Sends, checks the status code, and decodes the JSON body into `T`.
    func request<T: Decodable>(_ request: HTTPRequest, as type: T.Type = T.self) async throws -> (T, HTTPResponse) {
        let response = try await send(request)
        guard response.isSuccessful else { throw APIError.http(response) }
        do {
            return (try JSONDecoder().decode(T.self, from: response.body), response)
        } catch {
            throw APIError.decoding(error, response)
        }
    }
}
