# Project Report: Network Layer with GET and POST, using Built-in Frameworks Only

**Assignment 5:**
(i) Create a network layer with dummy URLs with GET and POST methods using built-in frameworks only.
(ii) Capture the JSON response, parse it and display it in the UI.
**Platforms:** Android (Kotlin) and iOS (Swift)
**Repository:** https://github.com/sanskritikumari/Androidtrainningassingment5
**Dummy API:** https://jsonplaceholder.typicode.com (a free fake REST API)
**Date:** December 2026

---

## 1. Abstract

A small, reusable network layer was built twice, once per platform, **without any third-party
library**:
- **Android:** `HttpURLConnection`, `org.json` and the plain `android.app.Activity`.
- **iOS:** `URLSession`, `Codable` and UIKit.

It builds requests, sends **GET** and **POST** (with a JSON body), checks status codes, turns
failures into typed errors, parses the JSON into models, and hands results to the UI on the main
thread. The apps call four dummy endpoints plus one that returns 404. They display the parsed data
as cards, together with the request line, status, timing, size and raw JSON. Offline tests check
the layer against a fake server; live UI tests ran the apps against the real API on an Android
emulator and an iPhone simulator.

## 2. Built-in components used

| Concern | Android | iOS |
|---|---|---|
| HTTP | `java.net.HttpURLConnection` | `URLSession.data(for:)` (async/await) |
| Request building | own `HttpRequest.Builder` + `URLEncoder` | own `HTTPRequest.Builder` + `URLComponents` / `URLQueryItem` |
| JSON → models | `org.json.JSONObject` / `JSONArray`, a `from(JSONObject)` factory per model | `Codable` + `JSONDecoder` (nested types decode automatically) |
| Models → JSON (POST body) | `JSONObject().put(…).toString()` | `JSONEncoder().encode(NewPost)` |
| Background work | `ExecutorService` (4 worker threads) | URLSession's own background threads |
| Back to the UI thread | `Executor { Handler(mainLooper).post(it) }` | `@MainActor` view controller + `Task { @MainActor in … }` |
| UI | `android.app.Activity`, `LinearLayout`, `TextView`, `EditText`, `Button`, `ProgressBar` | UIKit (`UIStackView`, `UILabel`, `UITextField`, `UIButton`) |
| Test doubles | fake HTTP server on a plain `java.net.ServerSocket` | `URLProtocol` subclass registered on a `URLSessionConfiguration` |

The Android app's `build.gradle` has **no runtime dependencies at all**. Test-only artefacts are
JUnit, AndroidX Test, and a JVM copy of `org.json`, which Android only stubs on the JVM.

## 3. Architecture of the network layer

```
┌──────────────── UI (main thread) ────────────────┐
│ buttons / POST form → status line, cards, raw JSON │
└───────────────┬───────────────────▲──────────────┘
                │ call               │ ApiResult / (Model, HTTPResponse) delivered on MAIN
┌───────────────▼───────────────────┴──────────────┐
│ API layer: JSONPlaceholder endpoints              │
│  getPosts(limit) · getPost(id) · getUsers() · createPost(NewPost) │
│  → builds HttpRequest, picks the model parser     │
└───────────────┬───────────────────▲──────────────┘
                │                    │ parse JSON → models (org.json / Codable)
┌───────────────▼───────────────────┴──────────────┐
│ HTTP client (background thread)                    │
│  set method, headers, timeouts · write JSON body   │
│  read status + body · measure time · map errors    │
└──────────────────────────────────────────────────┘
Errors: Network/transport · Timeout · Http (non-2xx, keeps the response) · Parsing/decoding
```

**Request lifecycle (both platforms):**
1. The UI calls an endpoint method.
2. The builder creates the request: `Accept: application/json`, the query string, and for POST
   `Content-Type: application/json` plus the encoded body.
3. The client sends it off the main thread and reads the status code and body.
4. Any status outside 200–299 becomes `Http` / `.http`, an error that keeps the full response, so
   the UI can still show the status and raw body.
5. The body is parsed into models. A mismatch becomes `Parsing` / `.decoding`.
6. The result goes back to the main thread, which renders the cards, the status line and the raw
   JSON.

## 4. Endpoints and how each is parsed

| Request | JSON shape | Model |
|---|---|---|
| `GET /posts?_limit=10` | array of objects | `List<Post>` / `[Post]` (`id, userId, title, body`) |
| `GET /posts/1` | one object | `Post` |
| `GET /users` | array of objects with **nested** `address` and `company` objects | `User(Address, Company)` |
| `POST /posts` with body `{"userId":1,"title":…,"body":…}` | the created object | `Post` (the dummy API answers `201` and `id: 101`) |
| `GET /posts/99999` | `{}` with status 404 | typed **HTTP error**, no model |

## 5. Live results (real API, from the CI runs)

### Android emulator (`LiveApiUiTest`)

| Request | Status | Time | Size | Parsed | Result delivered on |
|---|---|---|---|---|---|
| GET /posts?_limit=10 | **200** | 479 ms | 2,726 B | 10 posts | main |
| GET /posts/1 | **200** | 19 ms | 292 B | 1 post ("#1 sunt aut facere…") | main |
| GET /users | **200** | 24 ms | 5,645 B | 10 users (e.g. "Leanne Graham (@Bret)") | main |
| POST /posts | **201** | 32 ms | 120 B | "Created: id 101" | main |
| GET /posts/99999 | **404** | 57 ms | 2 B | error `Http` | main |

### iPhone simulator (`LiveAPIUITests`)

| Request | Status | Time | Size | Parsed | UI updated on |
|---|---|---|---|---|---|
| GET /posts?_limit=10 | **200** | 269 ms | 2,726 B | 10 posts | main |
| GET /posts/1 | **200** | 37 ms | 292 B | 1 post | main |
| GET /users | **200** | 27 ms | 5,645 B | 10 users | main |
| POST /posts | **201** | 127 ms | 108 B | "Created: id 101" | main |
| GET /posts/99999 | **404** | 26 ms | 2 B | error `http` | main |

**Observations**
- **The first request is the slow one** (479 ms / 269 ms vs 19–57 ms afterwards). It pays for DNS
  lookup, the TCP connection and the TLS handshake. Later requests reuse the open connection
  (HTTP keep-alive / connection pooling, built into both `HttpURLConnection` and `URLSession`).
- Both platforms received **identical payloads** (2,726 B for the posts, 5,645 B for the users),
  so the parsing results match exactly.
- The POST response size differs (120 vs 108 bytes) only because the default titles typed in the
  two apps differ.
- The 404 is handled **as data, not a crash**: the UI shows the status, the URL and the raw `{}`.
- Every result reached the UI on the **main** thread, while the network I/O ran on background
  threads.

## 6. Error handling

| Error type | When | Android | iOS |
|---|---|---|---|
| Network / transport | offline, DNS failure, connection refused, TLS | `ApiError.Network(IOException)` | `APIError.transport(URLError)` |
| Timeout | no answer within the timeout | `ApiError.Timeout` (connect 10 s, read 15 s) | `APIError.timeout` (`timeoutIntervalForRequest` 15 s) |
| HTTP | status outside 200–299 | `ApiError.Http(response)` | `APIError.http(response)` |
| Parsing / decoding | body doesn't match the model | `ApiError.Parsing(JSONException, body)` | `APIError.decoding(error, response)` |

## 7. Testing

| Suite | What it proves | Result |
|---|---|---|
| Android `NetworkLayerTest` (JVM, local fake server, offline) | URL/query/header building · GET list parsing + `_limit` query + `Accept` header · single object + nested objects · POST sends method, `Content-Type` and the exact JSON body, parses 201 · 404 → `Http` · bad JSON → `Parsing` · slow server → `Timeout` · nothing listening → `Network` | ✅ **8 / 8** |
| Android `LiveApiUiTest` (emulator, real API) | all 5 requests from the UI: status codes, item counts, POST id 101, 404 error, results on the main thread | ✅ passed |
| iOS `NetworkLayerTests` (stubbed `URLProtocol`, offline) | the same checks: builder, GET decode, nested decode, POST body/method/header, 404, decoding error, offline vs timeout | ✅ **7 / 7** |
| iOS `LiveAPIUITests` (simulator, real API) | all 5 requests from the UI | ✅ passed |

**Fixed during development:** the first Android test version used the JDK's
`com.sun.net.httpserver.HttpServer`. Android unit tests compile against `android.jar`, not the full
JDK, so that class isn't available. It was replaced by a 40-line HTTP server on
`java.net.ServerSocket`, which is also built in.

## 8. Key points

1. **Built-in is enough** for a clean network layer: `HttpURLConnection`/`org.json` and
   `URLSession`/`Codable` cover requests, JSON bodies, status handling and parsing.
2. **Separate the layers:** the HTTP client knows nothing about posts or users, and the API layer
   knows nothing about views. Each can be tested on its own.
3. **Never do network I/O on the main thread** (Android even forbids it with
   `NetworkOnMainThreadException`), and **always update the UI on the main thread**.
4. **Treat errors as values:** typed errors let the UI explain *what* went wrong (offline,
   timeout, 404, bad data) instead of crashing.
5. **Test without the network** by swapping the transport (local server / `URLProtocol`), and keep
   a small live test to prove the real integration.
