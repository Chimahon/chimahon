#pragma once

#include <cstdint>
#include <filesystem>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace native_epub {

struct Error : std::runtime_error { using std::runtime_error::runtime_error; };

struct Resource {
    std::string href;       // canonical package-relative path
    std::string media_type;
    std::string id;
    std::uint16_t compression = 0;
    std::uint64_t compressed_size = 0;
    std::uint64_t size = 0;
};

struct SpineItem {
    std::string idref;
    std::string href;
    std::string media_type;
    bool linear = true;
};

// One labelled navigation target. href is package-relative and carries no
// fragment; fragment is the percent-decoded element id inside it.
struct TocEntry {
    std::string label;
    std::string href;
    std::string fragment;
    int level = 0;
};

// Splits a document reference into a resolved package-relative resource path and
// a percent-decoded fragment. Returns false for external or malformed targets.
bool split_reference(const std::string& base_file, const std::string& reference,
                     std::string& href, std::string& fragment);

// EPUB3 navigation document (nav.xhtml) and EPUB2 NCX. Both return a flat list
// in reading order with nesting depth in level. Malformed input yields what was
// parsed before the error; neither throws.
std::vector<TocEntry> parse_nav_document(const std::string& xhtml, const std::string& nav_href);
std::vector<TocEntry> parse_ncx_document(const std::string& xml, const std::string& ncx_href);

// Searchable base text with optional original XHTML byte offsets, including collapsed word boundaries.
void stream_search_text(std::string_view xhtml, std::string& text, std::vector<std::size_t>* sources);

// One match inside a spine document. offset is a source byte offset, so the
// reader can restore the page the way it restores a progress anchor. Matching
// is case-insensitive and collapses document whitespace first, so phrases can
// cross inline markup.
struct SearchHit {
    int spine = -1;
    std::size_t offset = 0;
    std::string snippet;
};

class ExternalBook;

class Book {
public:
    static Book open(const std::filesystem::path& path);
    // Package with spine/hrefs supplied by the caller (Chimahon's EpubBook).
    // linear_spine holds package-relative hrefs in reading order.
    static std::shared_ptr<ExternalBook> open_external(
        std::filesystem::path base_dir, std::string title, std::string author,
        std::string content_directory, std::vector<std::string> linear_spine);
    const std::string& title() const noexcept { return title_; }
    const std::string& author() const noexcept { return author_; }
    const std::string& cover_href() const noexcept { return cover_href_; }
    const std::filesystem::path& path() const noexcept { return path_; }
    const std::string& package_path() const noexcept { return package_path_; }
    // EPUB package metadata used as the document writing-mode/page progression default.
    const std::string& primary_writing_mode() const noexcept { return primary_writing_mode_; }
    const std::string& page_progression_direction() const noexcept { return page_progression_; }
    const std::vector<Resource>& resources() const noexcept { return resources_; }
    const std::vector<SpineItem>& spine() const noexcept { return spine_; }
    const std::vector<TocEntry>& toc() const noexcept { return toc_; }
    virtual std::vector<std::uint8_t> read_resource(const std::string& package_relative_href) const;
    static std::string resolve_href(const std::string& base_file, const std::string& href);
    std::vector<SearchHit> search(const std::string& query, std::size_t limit) const;
    // Readable text around a source offset, expanded to sentence bounds. Used by
    // the reader's long-press action; returns an empty string when nothing maps.
    std::string text_around(int spine, std::size_t offset, std::size_t limit) const;
    // Text covered by a source byte range, for copying a selection.
    std::string text_range(int spine, std::size_t begin, std::size_t end) const;
    // Word (or punctuation-delimited phrase) around a source offset.
    std::pair<std::size_t, std::size_t> word_range(int spine, std::size_t offset) const;

private:
    struct ZipRecord { Resource resource; std::uint64_t local_offset = 0; std::uint32_t crc32 = 0; };
    std::filesystem::path path_;
    std::vector<std::uint8_t> bytes_;
    std::vector<ZipRecord> zip_records_;
    std::unordered_map<std::string, std::size_t> zip_index_;
    std::vector<Resource> resources_;
    std::unordered_map<std::string, std::string> id_to_href_;
    std::vector<SpineItem> spine_;
    std::vector<TocEntry> toc_;
    std::string package_path_, title_, author_, cover_href_, primary_writing_mode_, page_progression_;
    void parse_zip();
    std::vector<std::uint8_t> read_zip(const std::string& name) const;
protected:
    // ExternalBook fills these directly; keeps Book's public surface unchanged.
    std::string& title_field() { return title_; }
    std::string& author_field() { return author_; }
    std::string& package_path_field() { return package_path_; }
    std::string& primary_writing_mode_field() { return primary_writing_mode_; }
    std::vector<Resource>& resources_field() { return resources_; }
    std::vector<SpineItem>& spine_field() { return spine_; }
    // Chapter bytes via the virtual read_resource, so search/text helpers
    // work unchanged for ExternalBook (overridden chapter content included).
    std::vector<std::uint8_t> read_resource_text(const SpineItem& item, int spine) const;
};

// A book whose resources live in a Chimahon virtual book: spine order and
// the package directory come from the caller, chapter XHTML arrives
// per-chapter (web sources) or from the mirrored extracted tree, and
// images/CSS read from disk under base_dir. Same read_resource contract as
// the ZIP-backed Book, so all document code above it is shared.
class ExternalBook : public Book {
public:
    explicit ExternalBook(std::filesystem::path base_dir) : base_dir_(std::move(base_dir)) {}
    std::vector<std::uint8_t> read_resource(const std::string& package_relative_href) const override;
    void set_chapter_override(int spine, std::string xhtml);
    void set_writing_mode(std::string mode) { primary_writing_mode_field() = std::move(mode); }

private:
    std::filesystem::path base_dir_;
    std::unordered_map<int, std::string> overrides_;
    std::unordered_map<std::string, int> override_by_href_;
    friend class Book;
};

} // namespace native_epub
