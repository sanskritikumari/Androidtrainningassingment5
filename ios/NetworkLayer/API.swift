import Foundation

// MARK: - Models (Codable = JSON parsing built into Swift)

struct Post: Codable, Equatable {
    let id: Int
    let userId: Int
    let title: String
    let body: String
}

struct User: Codable, Equatable {
    struct Address: Codable, Equatable { let street: String; let city: String; let zipcode: String }
    struct Company: Codable, Equatable { let name: String; let catchPhrase: String }
    let id: Int
    let name: String
    let username: String
    let email: String
    let phone: String
    let website: String
    let address: Address          // nested JSON objects decode automatically
    let company: Company
}

/// Body for POST /posts.
struct NewPost: Encodable { let userId: Int; let title: String; let body: String }

// MARK: - API for the dummy REST service

/// https://jsonplaceholder.typicode.com: a free fake REST API.
struct JSONPlaceholderAPI {
    static let baseURL = URL(string: "https://jsonplaceholder.typicode.com")!
    let client: NetworkClient
    let baseURL: URL

    init(client: NetworkClient = NetworkClient(), baseURL: URL = JSONPlaceholderAPI.baseURL) {
        self.client = client
        self.baseURL = baseURL
    }

    private var builder: HTTPRequest.Builder { HTTPRequest.Builder(baseURL: baseURL) }

    /// GET /posts?_limit=N
    func posts(limit: Int = 10) async throws -> ([Post], HTTPResponse) {
        try await client.request(builder.get("posts").query("_limit", limit).build())
    }

    /// GET /posts/{id}
    func post(id: Int) async throws -> (Post, HTTPResponse) {
        try await client.request(builder.get("posts/\(id)").build())
    }

    /// GET /users
    func users() async throws -> ([User], HTTPResponse) {
        try await client.request(builder.get("users").build())
    }

    /// POST /posts with a JSON body (the dummy API answers 201 with id 101)
    func createPost(_ new: NewPost) async throws -> (Post, HTTPResponse) {
        try await client.request(try builder.post("posts", json: new).build())
    }
}

/// Pretty-prints JSON for display (falls back to the raw text).
func prettyJSON(_ data: Data) -> String {
    guard let object = try? JSONSerialization.jsonObject(with: data),
          let pretty = try? JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted, .sortedKeys]) else {
        return String(decoding: data, as: UTF8.self)
    }
    return String(decoding: pretty, as: UTF8.self)
}
