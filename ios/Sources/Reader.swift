import SwiftUI
import UniformTypeIdentifiers
import ImageIO

@main
struct KomikuReaderApp: App {
    var body: some Scene { WindowGroup { Library().tint(.indigo) } }
}

private struct Book: Identifiable, Codable, Hashable {
    let id: UUID
    let title: String
    let count: Int
    static var root: URL { FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Books") }
    var directory: URL { Self.root.appendingPathComponent(id.uuidString) }
    func page(_ index: Int) -> URL { directory.appendingPathComponent(String(index)) }
    static func saved() -> [Book] {
        let folders = (try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        return folders.compactMap { folder -> Book? in
            guard let data = try? Data(contentsOf: folder.appendingPathComponent("book.json")),
                  let book = try? JSONDecoder().decode(Book.self, from: data),
                  book.count > 0, book.id.uuidString == folder.lastPathComponent else { return nil }
            return book
        }.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }
    static func store(_ urls: [URL]) throws -> Book {
        guard let first = urls.first else { throw CocoaError(.fileReadUnknown) }
        let book = Book(id: UUID(), title: first.deletingPathExtension().lastPathComponent, count: urls.count)
        let fm = FileManager.default
        try fm.createDirectory(at: book.directory, withIntermediateDirectories: true)
        do {
            for (i, url) in urls.enumerated() {
                let scope = url.startAccessingSecurityScopedResource()
                defer { if scope { url.stopAccessingSecurityScopedResource() } }
                let local = book.page(i)
                try fm.copyItem(at: url, to: local)
                guard let source = CGImageSourceCreateWithURL(local as CFURL, nil), CGImageSourceGetCount(source) > 0 else {
                    throw CocoaError(.fileReadCorruptFile)
                }
            }
            try JSONEncoder().encode(book).write(to: book.directory.appendingPathComponent("book.json"), options: .atomic)
            return book
        } catch {
            try? fm.removeItem(at: book.directory)
            throw error
        }
    }
}

private struct SheetImage: View {
    let url: URL
    let size: Int
    @State private var image: UIImage?
    @State private var failed = false
    var body: some View {
        Group {
            if let image { Image(uiImage: image).resizable().scaledToFit() }
            else if failed { Image(systemName: "exclamationmark.triangle") }
            else { ProgressView() }
        }.task(id: url) {
            let file = url, pixels = size
            let result = await Task.detached(priority: .userInitiated) { () -> CGImage? in
                guard let source = CGImageSourceCreateWithURL(file as CFURL, nil) else { return nil }
                let opts: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: pixels]
                return CGImageSourceCreateThumbnailAtIndex(source, 0, opts as CFDictionary)
            }.value
            if !Task.isCancelled { image = result.map { UIImage(cgImage: $0) }; failed = result == nil }
        }.onDisappear { image = nil }
    }
}

private struct Reader: View {
    let book: Book
    @State private var index: Int
    init(book: Book) {
        self.book = book
        _index = State(initialValue: min(book.count - 1, max(0, UserDefaults.standard.integer(forKey: book.id.uuidString))))
    }
    var body: some View {
        TabView(selection: $index) {
            ForEach(0..<book.count, id: \.self) { i in
                ScrollView { SheetImage(url: book.page(i), size: 5000).frame(maxWidth: .infinity) }.tag(i)
            }
        }.tabViewStyle(.page(indexDisplayMode: .never)).background(Color.black)
            .navigationTitle("\(index + 1) / \(book.count)").navigationBarTitleDisplayMode(.inline)
            .onChange(of: index) { UserDefaults.standard.set($0, forKey: book.id.uuidString) }
    }
}

private struct Banner: UIViewRepresentable {
    func makeUIView(context: Context) -> UIView { ReaderBanner() }
    func updateUIView(_ uiView: UIView, context: Context) {}
}

private struct Support: View {
    @AppStorage("quietUntil") var quietUntil = 0.0
    @State private var ready = false
    @State private var busy = false
    @State private var notice = ""
    var body: some View {
        TimelineView(.periodic(from: .now, by: 15)) { tick in
            if quietUntil > tick.date.timeIntervalSince1970 {
                Text("Bebas iklan hingga \(Date(timeIntervalSince1970: quietUntil), style: .time)")
            } else {
                VStack(spacing: 12) {
                    if ready {
                        Banner().frame(width: 320, height: 50)
                        Button("Tonton video · Bebas iklan 30 menit") { show(true) }
                        Button("Tampilkan iklan selingan") { show(false) }
                    } else {
                        Button("Aktifkan Unity Ads (opsional)") {
                            busy = true
                            ReaderStartAds { ok in
                                busy = false; ready = ok; notice = ok ? "" : "Iklan tidak tersedia."
                            }
                        }
                    }
                    if !notice.isEmpty { Text(notice).font(.caption) }
                }.disabled(busy)
            }
        }
    }
    private func show(_ rewarded: Bool) {
        busy = true; notice = ""
        ReaderShow(rewarded) { complete in
            busy = false
            if rewarded && complete { quietUntil = Date().timeIntervalSince1970 + 1800 }
            else if !complete { notice = "Iklan dilewati atau tidak tersedia." }
        }
    }
}

private struct Library: View {
    @State private var books = Book.saved()
    @State private var importing = false
    @State private var copying = false
    @State private var problem = ""
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Pilih gambar di File. Satu impor menjadi satu buku, diurutkan berdasarkan nama file.").foregroundStyle(.secondary)
                    Button { importing = true } label: { Label("Impor halaman", systemImage: "plus") }
                        .buttonStyle(.borderedProminent).disabled(copying)
                    if copying { ProgressView("Menyalin halaman…") }
                    if !problem.isEmpty { Text(problem).foregroundStyle(.red) }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 135), spacing: 14)], spacing: 20) {
                        ForEach(books) { book in
                            NavigationLink(value: book) {
                                VStack(alignment: .leading) {
                                    SheetImage(url: book.page(0), size: 480).frame(maxWidth: .infinity).frame(height: 184)
                                        .background(Color.secondary.opacity(0.1)).clipShape(RoundedRectangle(cornerRadius: 12))
                                    Text(book.title).font(.headline).lineLimit(2)
                                    Text("\(book.count) halaman").font(.caption).foregroundStyle(.secondary)
                                }
                            }.buttonStyle(.plain)
                        }
                    }
                    Divider()
                    Support().frame(maxWidth: .infinity)
                }.padding()
            }.navigationTitle("Pustaka").navigationDestination(for: Book.self) { book in Reader(book: book) }
                .fileImporter(isPresented: $importing, allowedContentTypes: [.image], allowsMultipleSelection: true) { result in
                    do {
                        let urls = try result.get().sorted { $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending }
                        guard !urls.isEmpty else { return }
                        copying = true; problem = ""
                        Task {
                            defer { copying = false }
                            do {
                                let book = try await Task.detached { try Book.store(urls) }.value
                                books.insert(book, at: 0)
                            } catch { problem = error.localizedDescription }
                        }
                    } catch { problem = error.localizedDescription }
                }
        }
    }
}
