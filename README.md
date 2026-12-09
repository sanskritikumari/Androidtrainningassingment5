# Network Layer (built-in frameworks only): Android + iOS

A small, reusable **network layer** with **GET** and **POST**, used against the dummy REST API
[JSONPlaceholder](https://jsonplaceholder.typicode.com). The JSON responses are **parsed into models
and displayed** in the UI.

**No third-party libraries:**

| | Android | iOS |
|---|---|---|
| HTTP | `java.net.HttpURLConnection` | `URLSession` (async/await) |
| JSON | `org.json` (`JSONObject` / `JSONArray`) | `Codable` + `JSONDecoder` / `JSONEncoder` |
| Threads | `ExecutorService` worker pool → `Handler(mainLooper)` | URLSession's background threads → `@MainActor` |
| UI | plain `android.app.Activity` + framework views | UIKit |

📄 **Report:** [REPORT.md](REPORT.md)

## Endpoints in the app
| Request | Result shown |
|---|---|
| `GET /posts?_limit=10` | 10 post cards |
| `GET /posts/1` | one post |
| `GET /users` | 10 users with nested address and company |
| `POST /posts` (JSON body from the form) | the created post (`201`, `id: 101`) |
| `GET /posts/99999` | a typed **HTTP 404** error |

Every response shows the request line, status code, time, size, content type, the parsed cards,
and the pretty-printed raw JSON.

## Layer design
```
UI  ──calls──▶  API (endpoints → typed models)  ──▶  HTTP client (request builder, send, status check)
 ▲                                                        │ runs off the main thread
 └────────── result on the MAIN thread ◀── parse JSON ◀───┘
Errors: Network/transport · Timeout · Http(non-2xx) · Parsing/decoding
```

## Tests
- **Offline:** Android against a local fake HTTP server on a plain `ServerSocket`; iOS through a
  stub `URLProtocol`. They check GET/POST, headers, JSON bodies, nested parsing, 404, bad JSON,
  timeout and offline errors.
- **Live:** UI tests tap every request against the real dummy API on an Android emulator and an
  iPhone simulator.

## Run it
**Android:** open `android/` in Android Studio, or use `./gradlew testDebugUnitTest` / `./gradlew connectedDebugAndroidTest`.
**iOS:** `brew install xcodegen && cd ios && xcodegen generate && open NetworkLayer.xcodeproj`

## Screenshots: live API, from the CI runs

**Android emulator**

| GET /posts | GET /users | POST /posts | GET 404 |
|---|---|---|---|
| ![](docs/screenshots/android/1_get_posts.png) | ![](docs/screenshots/android/3_get_users.png) | ![](docs/screenshots/android/4_post_create.png) | ![](docs/screenshots/android/5_get_404.png) |

**iPhone simulator**

| GET /posts | GET /users | POST /posts | GET 404 |
|---|---|---|---|
| ![](docs/screenshots/ios/1_get_posts.png) | ![](docs/screenshots/ios/3_get_users.png) | ![](docs/screenshots/ios/4_post_create.png) | ![](docs/screenshots/ios/5_get_404.png) |
