import XCTest
@testable import NetworkLayer

/// Intercepts every request of a URLSession (built-in URLProtocol mechanism) and answers with a canned
/// response or error, so the network layer is tested offline and deterministically.
final class StubURLProtocol: URLProtocol {
    struct Stub { var status = 200; var json = "{}"; var error: URLError? }
    static var stub = Stub()
    static var lastRequest: URLRequest?
    static var lastBody: Data?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.lastRequest = request
        Self.lastBody = request.httpBody ?? request.httpBodyStream.map { stream in   // body arrives as a stream
            stream.open(); defer { stream.close() }
            var data = Data(); var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable { let n = stream.read(&buffer, maxLength: buffer.count); if n <= 0 { break }; data.append(buffer, count: n) }
            return data
        }
        if let error = Self.stub.error {
            client?.urlProtocol(self, didFailWithError: error)
            return
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: Self.stub.status, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": "application/json; charset=utf-8"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.stub.json.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class NetworkLayerTests: XCTestCase {

    private var api: JSONPlaceholderAPI!

    override func setUp() {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        api = JSONPlaceholderAPI(client: NetworkClient(session: URLSession(configuration: config)),
                                 baseURL: URL(string: "https://example.test")!)
        StubURLProtocol.stub = .init()
        StubURLProtocol.lastRequest = nil
        StubURLProtocol.lastBody = nil
    }

    func test1_builder_buildsURLQueryAndHeaders() throws {
        let r = HTTPRequest.Builder(baseURL: URL(string: "https://example.com")!)
            .get("posts").query("_limit", 10).query("q", "a b").build()
        XCTAssertEqual(r.url.absoluteString, "https://example.com/posts?_limit=10&q=a%20b")
        XCTAssertEqual(r.method, .get)
        XCTAssertEqual(r.headers["Accept"], "application/json")
        XCTAssertNil(r.body)
    }

    func test2_get_list_isDecoded() async throws {
        StubURLProtocol.stub.json = #"[{"userId":1,"id":1,"title":"first","body":"b1"},{"userId":1,"id":2,"title":"second","body":"b2"}]"#
        let (posts, response) = try await api.posts(limit: 10)
        XCTAssertEqual(posts.map(\.title), ["first", "second"])
        XCTAssertEqual(response.statusCode, 200)
        XCTAssertEqual(StubURLProtocol.lastRequest?.httpMethod, "GET")
        XCTAssertEqual(StubURLProtocol.lastRequest?.url?.query, "_limit=10")
        XCTAssertEqual(StubURLProtocol.lastRequest?.value(forHTTPHeaderField: "Accept"), "application/json")
    }

    func test3_nestedObjects_areDecoded() async throws {
        StubURLProtocol.stub.json = #"[{"id":1,"name":"Leanne Graham","username":"Bret","email":"a@b.c","phone":"1","website":"x.org","address":{"street":"Kulas Light","city":"Gwenborough","zipcode":"92998"},"company":{"name":"Romaguera-Crona","catchPhrase":"Multi-layered"}}]"#
        let (users, _) = try await api.users()
        XCTAssertEqual(users.first?.address.city, "Gwenborough")
        XCTAssertEqual(users.first?.company.name, "Romaguera-Crona")
    }

    func test4_post_sendsJSONBody_andDecodesCreatedObject() async throws {
        StubURLProtocol.stub = .init(status: 201, json: #"{"id":101,"userId":1,"title":"Hello","body":"World"}"#)
        let (post, response) = try await api.createPost(NewPost(userId: 1, title: "Hello", body: "World"))
        XCTAssertEqual(response.statusCode, 201)
        XCTAssertEqual(post.id, 101)
        XCTAssertEqual(StubURLProtocol.lastRequest?.httpMethod, "POST")
        XCTAssertTrue(StubURLProtocol.lastRequest?.value(forHTTPHeaderField: "Content-Type")?.hasPrefix("application/json") == true)
        let sent = try JSONSerialization.jsonObject(with: XCTUnwrap(StubURLProtocol.lastBody)) as? [String: Any]
        XCTAssertEqual(sent?["title"] as? String, "Hello")
        XCTAssertEqual(sent?["userId"] as? Int, 1)
    }

    func test5_non2xx_becomesHTTPError() async {
        StubURLProtocol.stub = .init(status: 404, json: "{}")
        do { _ = try await api.post(id: 99_999); XCTFail("expected an error") }
        catch APIError.http(let r) { XCTAssertEqual(r.statusCode, 404) }
        catch { XCTFail("wrong error \(error)") }
    }

    func test6_wrongJSON_becomesDecodingError() async {
        StubURLProtocol.stub.json = #"{"id": "not a number"}"#
        do { _ = try await api.post(id: 1); XCTFail("expected an error") }
        catch APIError.decoding { }
        catch { XCTFail("wrong error \(error)") }
    }

    func test7_offline_becomesTransportError_andTimeoutIsSeparate() async {
        StubURLProtocol.stub.error = URLError(.notConnectedToInternet)
        do { _ = try await api.posts(); XCTFail("expected an error") }
        catch APIError.transport(let e) { XCTAssertEqual(e.code, .notConnectedToInternet) }
        catch { XCTFail("wrong error \(error)") }

        StubURLProtocol.stub.error = URLError(.timedOut)
        do { _ = try await api.posts(); XCTFail("expected an error") }
        catch APIError.timeout { }
        catch { XCTFail("wrong error \(error)") }
    }
}
