#include "epub.hpp"
#include "xhtml.hpp"

#include <algorithm>
#include <array>
#include <cctype>
#include <cstring>
#include <fstream>
#include <limits>
#include <sstream>
#include <zlib.h>

// The upstream zlib subset available locally omits crc32.c, so provide the
// standard API entry point with the ZIP/zlib polynomial here.
extern "C" uLong ZEXPORT crc32(uLong crc, const Bytef* buf, uInt len) {
    static const std::array<std::uint32_t,256> table=[] { std::array<std::uint32_t,256> t{}; for(std::uint32_t n=0;n<256;++n){std::uint32_t c=n;for(int k=0;k<8;++k)c=(c&1)?(0xedb88320u^(c>>1)):(c>>1);t[n]=c;}return t;}();
    std::uint32_t c=static_cast<std::uint32_t>(crc)^0xffffffffu;
    if(buf)for(uInt i=0;i<len;++i)c=table[(c^buf[i])&0xff]^(c>>8);
    return static_cast<uLong>(c^0xffffffffu);
}

namespace native_epub {
namespace {
std::string utf8_path(const std::filesystem::path& p) {
    const auto u8=p.u8string();
    return std::string(reinterpret_cast<const char*>(u8.data()),u8.size());
}
std::string lower_copy(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}
constexpr std::uint64_t kMaxArchive = 2ull * 1024 * 1024 * 1024;
constexpr std::uint64_t kMaxEntry = 1024ull * 1024 * 1024;
constexpr std::uint32_t sig_eocd = 0x06054b50, sig_central = 0x02014b50, sig_local = 0x04034b50;

std::uint16_t u16(const std::vector<std::uint8_t>& b, std::size_t p) {
    if (p > b.size() || b.size()-p < 2) throw Error("truncated ZIP structure");
    return std::uint16_t(b[p]) | (std::uint16_t(b[p+1]) << 8);
}
std::uint32_t u32(const std::vector<std::uint8_t>& b, std::size_t p) {
    if (p > b.size() || b.size()-p < 4) throw Error("truncated ZIP structure");
    return std::uint32_t(b[p]) | (std::uint32_t(b[p+1]) << 8) | (std::uint32_t(b[p+2]) << 16) | (std::uint32_t(b[p+3]) << 24);
}
bool range(const std::vector<std::uint8_t>& b, std::uint64_t p, std::uint64_t n) { return p <= b.size() && n <= b.size()-p; }
std::string bytestr(const std::vector<std::uint8_t>& b, std::size_t p, std::size_t n) {
    if (!range(b,p,n)) throw Error("truncated ZIP string");
    return std::string(reinterpret_cast<const char*>(b.data()+p), n);
}
std::string percent_decode(const std::string& s) {
    std::string out; out.reserve(s.size());
    auto hex=[](char c)->int { if(c>='0'&&c<='9')return c-'0'; if(c>='a'&&c<='f')return c-'a'+10; if(c>='A'&&c<='F')return c-'A'+10; return -1; };
    for (std::size_t i=0;i<s.size();++i) {
        if (s[i]=='%') { if(i+2>=s.size()||hex(s[i+1])<0||hex(s[i+2])<0) throw Error("invalid percent escape in EPUB href"); out.push_back(char((hex(s[i+1])<<4)|hex(s[i+2]))); i+=2; }
        else out.push_back(s[i]);
    }
    return out;
}
std::string canonical(const std::string& raw) {
    std::string s=percent_decode(raw);
    std::replace(s.begin(),s.end(),'\\','/');
    if (!s.empty() && (s[0]=='/' || (s.size()>1 && s[1]==':'))) throw Error("absolute path in EPUB package reference");
    std::vector<std::string> parts; std::size_t at=0;
    while(at<=s.size()) { auto end=s.find('/',at); if(end==std::string::npos)end=s.size(); auto p=s.substr(at,end-at); if(p=="..") { if(parts.empty()) throw Error("EPUB path escapes archive root"); parts.pop_back(); } else if(!p.empty()&&p!=".") parts.push_back(p); if(end==s.size())break; at=end+1; }
    std::string out; for(const auto& p:parts){if(!out.empty())out+='/';out+=p;} return out;
}
std::string local_name(const std::string& n) { auto p=n.rfind(':'); return p==std::string::npos?n:n.substr(p+1); }
bool xml_space(char c){return c==' '||c=='\t'||c=='\r'||c=='\n';}
std::string entities(const std::string& s) {
    std::string o; o.reserve(s.size());
    for(std::size_t i=0;i<s.size();++i) {
        if(s[i]!='&'){o+=s[i];continue;} auto e=s.find(';',i+1); if(e==std::string::npos||e-i>16) throw Error("invalid XML entity"); std::string x=s.substr(i+1,e-i-1); i=e;
        if(x=="amp")o+='&'; else if(x=="lt")o+='<'; else if(x=="gt")o+='>'; else if(x=="quot")o+='"'; else if(x=="apos")o+='\'';
        else if(x.size()>1&&x[0]=='#') { unsigned long v=0; try {v=std::stoul(x.substr(x.size()>2&&(x[1]=='x'||x[1]=='X')?2:1),nullptr,x.size()>2&&(x[1]=='x'||x[1]=='X')?16:10);} catch(...) {throw Error("invalid numeric XML entity");}
            if(v>0x10ffff||(v>=0xd800&&v<=0xdfff))throw Error("invalid Unicode XML entity");
            if(v<0x80)o+=char(v); else if(v<0x800){o+=char(0xc0|(v>>6));o+=char(0x80|(v&63));} else if(v<0x10000){o+=char(0xe0|(v>>12));o+=char(0x80|((v>>6)&63));o+=char(0x80|(v&63));} else{o+=char(0xf0|(v>>18));o+=char(0x80|((v>>12)&63));o+=char(0x80|((v>>6)&63));o+=char(0x80|(v&63));}
        } else throw Error("unsupported named XML entity (OPF must declare standard entities inline)");
    } return o;
}
struct Tag { std::string name; std::unordered_map<std::string,std::string> attrs; bool closing=false,self=false; };
bool next_tag(const std::string& x,std::size_t& pos,Tag& t,std::string* text=nullptr) {
    while(pos<x.size()) {
        auto lt=x.find('<',pos); if(lt==std::string::npos){if(text)*text+=entities(x.substr(pos));pos=x.size();return false;}
        if(text&&lt>pos)*text+=entities(x.substr(pos,lt-pos)); pos=lt;
        if(x.compare(pos,4,"<!--")==0){auto e=x.find("-->",pos+4);if(e==std::string::npos)throw Error("unterminated XML comment");pos=e+3;continue;}
        if(x.compare(pos,2,"<?")==0){auto e=x.find("?>",pos+2);if(e==std::string::npos)throw Error("unterminated XML declaration");pos=e+2;continue;}
        if(x.compare(pos,9,"<![CDATA[")==0){auto e=x.find("]]>",pos+9);if(e==std::string::npos)throw Error("unterminated CDATA");if(text)*text+=x.substr(pos+9,e-pos-9);pos=e+3;continue;}
        if(x.compare(pos,2,"<!")==0){auto e=x.find('>',pos+2);if(e==std::string::npos)throw Error("unterminated XML declaration");pos=e+1;continue;}
        ++pos; t=Tag{}; if(pos<x.size()&&x[pos]=='/'){t.closing=true;++pos;} while(pos<x.size()&&xml_space(x[pos]))++pos;
        auto n=pos;while(pos<x.size()&&!xml_space(x[pos])&&x[pos]!='/'&&x[pos]!='>')++pos;if(n==pos)throw Error("malformed XML tag");t.name=local_name(x.substr(n,pos-n));
        while(pos<x.size()) { while(pos<x.size()&&xml_space(x[pos]))++pos; if(pos>=x.size())break; if(x[pos]=='>'){++pos;return true;} if(x[pos]=='/'&&pos+1<x.size()&&x[pos+1]=='>'){t.self=true;pos+=2;return true;}
            auto a=pos;while(pos<x.size()&&!xml_space(x[pos])&&x[pos]!='='&&x[pos]!='>'&&x[pos]!='/')++pos;if(a==pos)throw Error("malformed XML attribute");std::string key=local_name(x.substr(a,pos-a)); while(pos<x.size()&&xml_space(x[pos]))++pos;if(pos>=x.size()||x[pos++]!='=')throw Error("XML attribute has no value");while(pos<x.size()&&xml_space(x[pos]))++pos;if(pos>=x.size()||(x[pos]!='\''&&x[pos]!='"'))throw Error("XML attribute value must be quoted");char q=x[pos++];auto v=pos;auto e=x.find(q,pos);if(e==std::string::npos)throw Error("unterminated XML attribute");t.attrs[key]=entities(x.substr(v,e-v));pos=e+1;
        }
    } return false;
}
std::string attr(const Tag& t,const char* n){auto i=t.attrs.find(n);return i==t.attrs.end()?"":i->second;}
std::string unfragment(std::string s){auto q=s.find_first_of("?#");if(q!=std::string::npos)s.resize(q);return s;}

// --- Table of contents -----------------------------------------------------
constexpr std::size_t kMaxTocEntries = 2000;
constexpr int kMaxTocDepth = 8;

std::string elem_name(const std::string& tag) {
    auto colon = tag.rfind(':');
    return colon == std::string::npos ? tag : tag.substr(colon + 1);
}

bool token_contains(const std::string& value, const std::string& token) {
    std::string lower = lower_copy(value);
    std::size_t at = 0;
    while (at < lower.size()) {
        while (at < lower.size() && std::isspace(static_cast<unsigned char>(lower[at]))) ++at;
        auto end = at;
        while (end < lower.size() && !std::isspace(static_cast<unsigned char>(lower[end]))) ++end;
        if (end > at && lower.compare(at, end - at, token) == 0) return true;
        at = end + 1;
    }
    return false;
}

std::string collapse_space(const std::string& text) {
    std::string out;
    bool gap = false;
    for (char c : text) {
        if (std::isspace(static_cast<unsigned char>(c))) {
            gap = !out.empty();
            continue;
        }
        if (gap) out.push_back(' ');
        gap = false;
        out.push_back(c);
    }
    return out;
}

void collect_text(const epub::Node& node, std::string& out) {
    if (node.kind == epub::Node::Kind::text) out += node.text;
    for (const auto& child : node.children) collect_text(*child, out);
}

std::string node_text(const epub::Node& node) {
    std::string text;
    collect_text(node, text);
    return collapse_space(text);
}

const epub::Node* first_child(const epub::Node& node, const std::string& name) {
    for (const auto& child : node.children)
        if (child->kind == epub::Node::Kind::element && elem_name(child->tag) == name) return child.get();
    return nullptr;
}

const epub::Node* first_descendant(const epub::Node& node, const std::string& name) {
    for (const auto& child : node.children) {
        if (child->kind != epub::Node::Kind::element) continue;
        if (elem_name(child->tag) == name) return child.get();
    }
    for (const auto& child : node.children) {
        if (child->kind != epub::Node::Kind::element) continue;
        if (const auto* found = first_descendant(*child, name)) return found;
    }
    return nullptr;
}

bool push_entry(const std::string& label, const std::string& src, const std::string& base,
                int level, std::vector<TocEntry>& out) {
    if (label.empty() || src.empty() || out.size() >= kMaxTocEntries) return false;
    std::string href, fragment;
    if (!split_reference(base, src, href, fragment)) return false;
    out.push_back({label, href, fragment, level});
    return true;
}

// --- Search ----------------------------------------------------------------
bool search_hidden(const std::string& tag) {
    return tag == "head" || tag == "style" || tag == "script" || tag == "title" ||
           tag == "rt" || tag == "rp" || tag == "rtc";
}

// Block boundaries read as a line break, so they separate words for search and
// keep snippets readable when a match spans two paragraphs.
bool search_block(const std::string& tag) {
    return tag == "p" || tag == "div" || tag == "br" || tag == "li" || tag == "ul" ||
           tag == "ol" || tag == "h1" || tag == "h2" || tag == "h3" || tag == "h4" ||
           tag == "h5" || tag == "h6" || tag == "blockquote" || tag == "pre" ||
           tag == "figure" || tag == "figcaption" || tag == "section" ||
           tag == "article" || tag == "header" || tag == "footer" || tag == "dd" ||
           tag == "dt" || tag == "td" || tag == "th" || tag == "tr" || tag == "hr";
}

// Collects visible text with collapsed whitespace and the source byte offset of
// every collected byte, so a match can be turned back into a source position.
// pending_space carries across node boundaries, so "The <em>Needle</em>" joins
// with a single space instead of running the words together.
void collect_search_text(const epub::Node& node, std::string& text,
                         std::vector<std::size_t>& sources, bool& pending_space) {
    if (node.kind == epub::Node::Kind::text) {
        for (std::size_t i = 0; i < node.text.size(); ++i) {
            const unsigned char c = static_cast<unsigned char>(node.text[i]);
            const std::size_t source =
                i < node.text_source_map.size() ? node.text_source_map[i] : node.source_begin + i;
            if (std::isspace(c)) {
                pending_space = !text.empty();
                continue;
            }
            if (pending_space) {
                text.push_back(' ');
                sources.push_back(source);
                pending_space = false;
            }
            text.push_back(node.text[i]);
            sources.push_back(source);
        }
        return;
    }
    if (node.kind == epub::Node::Kind::element && search_hidden(elem_name(node.tag))) return;
    const bool block =
        node.kind == epub::Node::Kind::element && search_block(elem_name(node.tag));
    if (block) pending_space = !text.empty();
    for (const auto& child : node.children)
        collect_search_text(*child, text, sources, pending_space);
    if (block) pending_space = !text.empty();
}

std::string snippet_around(const std::string& text, std::size_t at, std::size_t length) {
    const std::size_t radius = 32;
    std::size_t begin = at > radius ? at - radius : 0;
    std::size_t end = std::min(text.size(), at + length + radius);
    // Never cut a UTF-8 code point in half.
    while (begin < at && (static_cast<unsigned char>(text[begin]) & 0xc0) == 0x80) ++begin;
    while (end < text.size() && (static_cast<unsigned char>(text[end]) & 0xc0) == 0x80) ++end;
    std::string out;
    if (begin > 0) out += "…";
    out += text.substr(begin, end - begin);
    if (end < text.size()) out += "…";
    return out;
}
}

Book Book::open(const std::filesystem::path& p) {
    Book b; b.path_=p;
    std::ifstream f(p,std::ios::binary); if(!f)throw Error("cannot open EPUB file: "+utf8_path(p));
    f.seekg(0,std::ios::end); auto end=f.tellg();if(end<0||std::uint64_t(end)>kMaxArchive)throw Error("EPUB archive exceeds 2 GiB safety limit");f.seekg(0);
    b.bytes_.resize(static_cast<std::size_t>(end));if(!b.bytes_.empty()&&!f.read(reinterpret_cast<char*>(b.bytes_.data()),end))throw Error("failed reading EPUB file");b.parse_zip();
    auto container=b.read_zip("META-INF/container.xml"); std::string cx(container.begin(),container.end()); std::size_t pos=0;Tag t;bool rootfile=false;
    while(next_tag(cx,pos,t)){if(!t.closing&&t.name=="rootfile"){auto full=attr(t,"full-path");if(full.empty())throw Error("container rootfile has no full-path");b.package_path_=canonical(full);rootfile=true;break;}}
    if(!rootfile)throw Error("container.xml contains no rootfile");
    auto opf=b.read_zip(b.package_path_);std::string ox(opf.begin(),opf.end());std::size_t x=0; std::vector<std::pair<std::string,bool>> itemrefs; std::string* text_target=nullptr; std::string cover_id;
    std::string nav_href, ncx_href, spine_toc;
    while(next_tag(ox,x,t,text_target)) {
        if(!t.closing&&(t.name=="title"||t.name=="creator")){
            text_target=t.name=="title"?&b.title_:&b.author_;
            if(t.self)text_target=nullptr;
            continue;
        }
        if(t.closing&&(t.name=="title"||t.name=="creator")){text_target=nullptr;continue;}
        if(!t.closing&&t.name=="item") {
            auto id=attr(t,"id"),href=attr(t,"href"),mt=attr(t,"media-type");
            if(id.empty()||href.empty())continue;
            std::string full=resolve_href(b.package_path_,href);
            Resource r{full,mt,id};
            auto zi=b.zip_index_.find(full);
            if(zi==b.zip_index_.end())throw Error("manifest resource missing from ZIP: "+full);
            r.compression=b.zip_records_[zi->second].resource.compression;
            r.compressed_size=b.zip_records_[zi->second].resource.compressed_size;
            r.size=b.zip_records_[zi->second].resource.size;
            b.resources_.push_back(r);b.id_to_href_[id]=full;
            auto properties=attr(t,"properties");
            if(properties.find("cover-image")!=std::string::npos)b.cover_href_=full;
            if(token_contains(properties,"nav"))nav_href=full;
            if(mt=="application/x-dtbncx+xml")ncx_href=full;
        }
        else if(!t.closing&&t.name=="itemref"){auto id=attr(t,"idref");if(!id.empty())itemrefs.emplace_back(id,attr(t,"linear")!="no");}
        else if(!t.closing&&t.name=="meta"){
            if(attr(t,"name")=="primary-writing-mode")b.primary_writing_mode_=attr(t,"content");
            else if(attr(t,"name")=="cover")cover_id=attr(t,"content");
        }
        else if(!t.closing&&t.name=="spine"){b.page_progression_=attr(t,"page-progression-direction");spine_toc=attr(t,"toc");}
    }
    if(ncx_href.empty()&&!spine_toc.empty()){auto it=b.id_to_href_.find(spine_toc);if(it!=b.id_to_href_.end())ncx_href=it->second;}
    if(b.cover_href_.empty()&&!cover_id.empty()){auto it=b.id_to_href_.find(cover_id);if(it!=b.id_to_href_.end())b.cover_href_=it->second;}
    if(b.cover_href_.empty()){
        for(const auto& r:b.resources_){
            if(r.media_type.rfind("image/",0)!=0)continue;
            std::string id_l=lower_copy(r.id),href_l=lower_copy(r.href);
            if(id_l.find("cover")!=std::string::npos||href_l.find("cover")!=std::string::npos){b.cover_href_=r.href;break;}
        }
    }
    std::unordered_map<std::string, std::size_t> id_to_res;
    id_to_res.reserve(b.resources_.size());
    for (std::size_t ri = 0; ri < b.resources_.size(); ++ri) id_to_res[b.resources_[ri].id] = ri;
    for(const auto& item:itemrefs){const auto& id=item.first;auto it=b.id_to_href_.find(id);if(it==b.id_to_href_.end())throw Error("spine references missing manifest id: "+id);auto ri=id_to_res.find(id);if(ri==id_to_res.end())continue;b.spine_.push_back({id,it->second,b.resources_[ri->second].media_type,item.second});}
    if(b.title_.empty()) b.title_=utf8_path(p.stem());
    if(b.spine_.empty())throw Error("OPF spine is empty");
    // A broken navigation document must never prevent opening the book. EPUB3
    // nav wins because it can nest deeper and is what modern tools emit.
    if(!nav_href.empty()){
        try{auto bytes=b.read_zip(nav_href);b.toc_=parse_nav_document(std::string(bytes.begin(),bytes.end()),nav_href);}catch(const std::exception&){}
    }
    if(b.toc_.empty()&&!ncx_href.empty()){
        try{auto bytes=b.read_zip(ncx_href);b.toc_=parse_ncx_document(std::string(bytes.begin(),bytes.end()),ncx_href);}catch(const std::exception&){}
    }
    return b;
}

void Book::parse_zip() {
    if(bytes_.size()<22)throw Error("not a ZIP archive");
    std::size_t start=bytes_.size()>65557?bytes_.size()-65557:0, eocd=std::string::npos;
    for(std::size_t i=bytes_.size()-22;;--i){if(u32(bytes_,i)==sig_eocd){auto comment=u16(bytes_,i+20);if(range(bytes_,i,22+comment)){eocd=i;break;}}if(i==start)break;}
    if(eocd==std::string::npos)throw Error("ZIP end-of-central-directory record not found");
    auto disk=u16(bytes_,eocd+4), cddisk=u16(bytes_,eocd+6), diskcount=u16(bytes_,eocd+8), count=u16(bytes_,eocd+10);auto cdsize=u32(bytes_,eocd+12);auto cdoff=u32(bytes_,eocd+16);
    if(disk||cddisk||diskcount!=count)throw Error("multi-disk ZIP is unsupported");if(count==0xffff||cdsize==0xffffffffu||cdoff==0xffffffffu)throw Error("ZIP64 EPUB is unsupported");if(count>100000||!range(bytes_,cdoff,cdsize))throw Error("invalid ZIP central directory bounds");
    std::size_t cur=cdoff;zip_records_.reserve(count);
    for(unsigned n=0;n<count;++n){if(!range(bytes_,cur,46)||u32(bytes_,cur)!=sig_central)throw Error("invalid ZIP central directory entry");auto flags=u16(bytes_,cur+8), method=u16(bytes_,cur+10);auto crc=u32(bytes_,cur+16),cs=u32(bytes_,cur+20),us=u32(bytes_,cur+24);auto nl=u16(bytes_,cur+28),el=u16(bytes_,cur+30),cl=u16(bytes_,cur+32);auto off=u32(bytes_,cur+42);if(!range(bytes_,cur,46ull+nl+el+cl))throw Error("truncated ZIP central entry");std::string name=bytestr(bytes_,cur+46,nl);cur+=46+nl+el+cl;
        if(flags&1)throw Error("encrypted ZIP entries are unsupported");if(us>kMaxEntry||cs>kMaxEntry)throw Error("ZIP entry exceeds 1 GiB safety limit");if(method!=0&&method!=8)throw Error("unsupported ZIP compression method "+std::to_string(method));if(name.empty()||name.back()=='/')continue;
        std::string norm=canonical(name);if(norm.empty())continue;if(zip_index_.count(norm))throw Error("duplicate normalized ZIP path: "+norm);ZipRecord z;z.resource.href=norm;z.resource.compression=method;z.resource.compressed_size=cs;z.resource.size=us;z.local_offset=off;z.crc32=crc;zip_index_[norm]=zip_records_.size();zip_records_.push_back(std::move(z));
    }
}

std::vector<std::uint8_t> Book::read_zip(const std::string& input) const {
    auto name=canonical(input);auto it=zip_index_.find(name);if(it==zip_index_.end())throw Error("EPUB resource not found: "+name);const auto& z=zip_records_[it->second];auto p=z.local_offset;
    if(!range(bytes_,p,30)||u32(bytes_,p)!=sig_local)throw Error("invalid ZIP local header: "+name);auto nl=u16(bytes_,p+26),el=u16(bytes_,p+28);std::uint64_t data=p+30ull+nl+el;if(!range(bytes_,p,30ull+nl+el)||!range(bytes_,data,z.resource.compressed_size))throw Error("ZIP entry data is out of bounds: "+name);
    std::vector<std::uint8_t> out(static_cast<std::size_t>(z.resource.size));const auto* in=bytes_.data()+data;
    if(z.resource.compression==0){if(z.resource.compressed_size!=z.resource.size)throw Error("stored ZIP entry has inconsistent sizes: "+name);std::copy(in,in+z.resource.size,out.begin());}
    else {z_stream s{};if(inflateInit2(&s,-MAX_WBITS)!=Z_OK)throw Error("could not initialize raw DEFLATE decoder");s.next_in=const_cast<Bytef*>(reinterpret_cast<const Bytef*>(in));s.avail_in=static_cast<uInt>(z.resource.compressed_size);std::uint8_t dummy=0;s.next_out=out.empty()?&dummy:out.data();s.avail_out=out.empty()?1u:static_cast<uInt>(out.size());int rc=inflate(&s,Z_FINISH);inflateEnd(&s);if(rc!=Z_STREAM_END||s.total_out!=z.resource.size)throw Error("invalid or truncated DEFLATE data: "+name);}
    uLong crc=::crc32(0L,Z_NULL,0);std::size_t off=0;while(off<out.size()){auto n=std::min<std::size_t>(out.size()-off,std::numeric_limits<uInt>::max());crc=::crc32(crc,out.data()+off,static_cast<uInt>(n));off+=n;}if(std::uint32_t(crc)!=z.crc32)throw Error("CRC32 mismatch in ZIP entry: "+name);return out;
}

std::vector<std::uint8_t> Book::read_resource(const std::string& href) const {return read_zip(href);}
std::vector<std::uint8_t> Book::read_resource_text(const SpineItem& item, int spine) const {
    return read_resource(item.href);
}

// --- ExternalBook -----------------------------------------------------------
// Spine order and package directory are supplied by Chimahon (its EpubBook);
// chapter XHTML may be an in-memory override (web sources, via
// set_chapter_override) or read from the mirrored extracted tree. Images and
// stylesheets read straight from base_dir. Paths are package-relative with
// forward slashes regardless of platform.
std::shared_ptr<ExternalBook> Book::open_external(
    std::filesystem::path base_dir, std::string title, std::string author,
    std::string content_directory, std::vector<std::string> linear_spine) {
    auto book = std::make_shared<ExternalBook>(std::move(base_dir));
    book->title_field() = std::move(title);
    book->author_field() = std::move(author);
    book->package_path_field() = content_directory;
    auto& spine = book->spine_field();
    auto& resources = book->resources_field();
    spine.reserve(linear_spine.size());
    resources.reserve(linear_spine.size());
    for (auto& href : linear_spine) {
        // Callers pass package-relative hrefs already including the content
        // directory (Chimahon's getChapterHref prepends it); only prepend
        // when it isn't already the prefix.
        const std::string full = (!content_directory.empty() &&
                                  href.rfind(content_directory, 0) == 0)
                                     ? canonical(href)
                                     : canonical(content_directory + href);
        SpineItem item;
        item.idref = "ext" + std::to_string(spine.size());
        item.href = full;
        item.media_type = "application/xhtml+xml";
        item.linear = true;
        spine.push_back(item);
        resources.push_back(Resource{full, item.media_type, item.idref});
    }
    return book;
}

void ExternalBook::set_chapter_override(int spine, std::string xhtml) {
    overrides_[spine] = std::move(xhtml);
    const auto& items = spine_field();
    if (spine >= 0 && std::size_t(spine) < items.size())
        override_by_href_[items[std::size_t(spine)].href] = spine;
}

std::vector<std::uint8_t> ExternalBook::read_resource(const std::string& package_relative_href) const {
    const std::string name = canonical(package_relative_href);
    // Chapter XHTML override: the exact object Chimahon handed us.
    if (const auto oi = override_by_href_.find(name); oi != override_by_href_.end()) {
        const auto& html = overrides_.at(oi->second);
        return std::vector<std::uint8_t>(html.begin(), html.end());
    }
    // Reject package escapes: a crafted href must not read outside base_dir_.
    if (name.empty() || name.front() == '/' || name.rfind("../", 0) == 0 ||
        name.find("/../") != std::string::npos)
        throw Error("EPUB resource escapes base directory: " + name);
    const std::filesystem::path path = base_dir_ / std::filesystem::u8path(name);
    std::ifstream f(path, std::ios::binary);
    if (!f) throw Error("EPUB resource not found: " + name);
    f.seekg(0, std::ios::end);
    const auto end = f.tellg();
    if (end < 0 || std::uint64_t(end) > kMaxEntry) throw Error("EPUB resource too large: " + name);
    f.seekg(0);
    std::vector<std::uint8_t> out(static_cast<std::size_t>(end));
    if (!out.empty() && !f.read(reinterpret_cast<char*>(out.data()), end))
        throw Error("failed reading EPUB resource: " + name);
    return out;
}
std::string Book::resolve_href(const std::string& base_file,const std::string& href) {
    auto target=unfragment(href);if(target.empty())return canonical(base_file);if(target.find(':')!=std::string::npos&&target.find('/')>target.find(':'))throw Error("external URI in EPUB resource reference");auto slash=base_file.rfind('/');std::string base=slash==std::string::npos?"":base_file.substr(0,slash+1);return canonical(base+target);
}

bool split_reference(const std::string& base_file, const std::string& reference,
                     std::string& href, std::string& fragment) {
    try {
        const auto hash = reference.find('#');
        const std::string path = hash == std::string::npos ? reference : reference.substr(0, hash);
        const std::string raw = hash == std::string::npos ? std::string{} : reference.substr(hash + 1);
        if (!path.empty() && path.find(':') != std::string::npos &&
            path.find('/') > path.find(':')) {
            return false; // external URI
        }
        href = path.empty() ? canonical(base_file) : Book::resolve_href(base_file, path);
        fragment = percent_decode(raw);
        return !href.empty();
    } catch (const std::exception&) {
        return false;
    }
}

namespace {
void parse_nav_list(const epub::Node& list, int level, const std::string& base,
                    std::vector<TocEntry>& out, int depth) {
    if (depth > kMaxTocDepth || out.size() >= kMaxTocEntries) return;
    for (const auto& child : list.children) {
        if (child->kind != epub::Node::Kind::element) continue;
        if (elem_name(child->tag) != "li") continue;
        const auto* anchor = first_child(*child, "a");
        const auto* label_node = anchor ? anchor : first_child(*child, "span");
        bool pushed = false;
        if (label_node) {
            const auto label = node_text(*label_node);
            const auto src = anchor ? anchor->attr("href") : std::string{};
            pushed = push_entry(label, src, base, level, out);
        }
        // A heading with no link is not shown, so its children take its place
        // instead of appearing indented under nothing.
        if (const auto* nested = first_child(*child, "ol"))
            parse_nav_list(*nested, level + (pushed ? 1 : 0), base, out, depth + 1);
        else if (const auto* bullets = first_child(*child, "ul"))
            parse_nav_list(*bullets, level + (pushed ? 1 : 0), base, out, depth + 1);
    }
}

void parse_ncx_points(const epub::Node& parent, int level, const std::string& base,
                      std::vector<TocEntry>& out, int depth) {
    if (depth > kMaxTocDepth || out.size() >= kMaxTocEntries) return;
    for (const auto& child : parent.children) {
        if (child->kind != epub::Node::Kind::element) continue;
        if (elem_name(child->tag) != "navpoint") continue;
        const auto* label_node = first_descendant(*child, "navlabel");
        const auto* content = first_descendant(*child, "content");
        const auto label = label_node ? node_text(*label_node) : std::string{};
        const auto src = content ? content->attr("src") : std::string{};
        const bool pushed = push_entry(label, src, base, level, out);
        parse_ncx_points(*child, level + (pushed ? 1 : 0), base, out, depth + 1);
    }
}
} // namespace

std::vector<TocEntry> parse_nav_document(const std::string& xhtml, const std::string& nav_href) {
    std::vector<TocEntry> out;
    auto parsed = epub::parse_xhtml(xhtml);
    if (!parsed.root) return out;

    const epub::Node* toc_nav = nullptr;
    const epub::Node* any_nav = nullptr;
    // Breadth-first so the toc nav wins over a landmarks/page-list nav.
    std::vector<const epub::Node*> pending{parsed.root.get()};
    for (std::size_t i = 0; i < pending.size() && i < 100000; ++i) {
        const epub::Node* node = pending[i];
        if (node->kind == epub::Node::Kind::element && elem_name(node->tag) == "nav") {
            if (!any_nav) any_nav = node;
            std::string type = node->attr("epub:type");
            if (type.empty()) type = node->attr("type");
            if (!toc_nav && token_contains(type, "toc")) toc_nav = node;
        }
        for (const auto& child : node->children)
            if (child->kind == epub::Node::Kind::element) pending.push_back(child.get());
    }
    const epub::Node* nav = toc_nav ? toc_nav : any_nav;
    if (!nav) return out;
    const epub::Node* list = first_descendant(*nav, "ol");
    if (!list) list = first_descendant(*nav, "ul");
    if (list) parse_nav_list(*list, 0, nav_href, out, 0);
    return out;
}

std::vector<TocEntry> parse_ncx_document(const std::string& xml, const std::string& ncx_href) {
    std::vector<TocEntry> out;
    auto parsed = epub::parse_xhtml(xml);
    if (!parsed.root) return out;
    const epub::Node* map = first_descendant(*parsed.root, "navmap");
    if (!map) return out;
    parse_ncx_points(*map, 0, ncx_href, out, 0);
    return out;
}

// Fast single-pass streaming XHTML text extractor for full-book search.
// Avoids allocating a full DOM tree per chapter; computes exact `sources`
// offsets only when `sources != nullptr` (we only need them when a chapter hits).
void stream_search_text(std::string_view s, std::string& text,
                        std::vector<std::size_t>* sources) {
    text.clear();
    if (sources) sources->clear();
    text.reserve(s.size() / 2);
    if (sources) sources->reserve(s.size() / 2);
    bool pending_space = false;
    int hidden_depth = 0;
    std::vector<std::string> hidden_stack;
    auto push_byte = [&](char ch, std::size_t src) {
        const unsigned char c = static_cast<unsigned char>(ch);
        if (std::isspace(c)) {
            pending_space = !text.empty();
            return;
        }
        if (pending_space) {
            text.push_back(' ');
            if (sources) sources->push_back(src);
            pending_space = false;
        }
        text.push_back(ch);
        if (sources) sources->push_back(src);
    };
    auto emit_cp = [&](std::uint32_t cp, std::size_t src) {
        if (cp <= 0x7f) {
            push_byte(char(cp), src);
        } else if (cp <= 0x7ff) {
            push_byte(char(0xc0 | (cp >> 6)), src);
            push_byte(char(0x80 | (cp & 63)), src);
        } else if (cp <= 0xffff) {
            push_byte(char(0xe0 | (cp >> 12)), src);
            push_byte(char(0x80 | ((cp >> 6) & 63)), src);
            push_byte(char(0x80 | (cp & 63)), src);
        } else {
            push_byte(char(0xf0 | (cp >> 18)), src);
            push_byte(char(0x80 | ((cp >> 12) & 63)), src);
            push_byte(char(0x80 | ((cp >> 6) & 63)), src);
            push_byte(char(0x80 | (cp & 63)), src);
        }
    };
    std::size_t i = 0;
    while (i < s.size()) {
        if (s[i] != '<') {
            auto e = s.find('<', i);
            if (e == std::string_view::npos) e = s.size();
            if (hidden_depth == 0) {
                for (std::size_t p = i; p < e;) {
                    if (s[p] == '&') {
                        auto semi = s.find(';', p + 1);
                        if (semi != std::string_view::npos && semi < e && semi - p < 16) {
                            std::string_view ent = s.substr(p + 1, semi - p - 1);
                            std::uint32_t cp = 0;
                            bool known = false;
                            if (ent == "amp") { cp = '&'; known = true; }
                            else if (ent == "lt") { cp = '<'; known = true; }
                            else if (ent == "gt") { cp = '>'; known = true; }
                            else if (ent == "quot") { cp = '"'; known = true; }
                            else if (ent == "apos") { cp = '\''; known = true; }
                            else if (ent == "nbsp") { cp = 0x00A0; known = true; }
                            else if (ent == "hellip") { cp = 0x2026; known = true; }
                            else if (ent == "mdash") { cp = 0x2014; known = true; }
                            else if (ent == "ndash") { cp = 0x2013; known = true; }
                            else if (!ent.empty() && ent[0] == '#') {
                                int base = 10;
                                std::size_t d = 1;
                                if (d < ent.size() && (ent[d] == 'x' || ent[d] == 'X')) { base = 16; ++d; }
                                if (d < ent.size()) {
                                    std::uint32_t val = 0;
                                    bool ok = true;
                                    for (; d < ent.size(); ++d) {
                                        char ch = ent[d];
                                        int digit = -1;
                                        if (ch >= '0' && ch <= '9') digit = ch - '0';
                                        else if (base == 16 && ch >= 'a' && ch <= 'f') digit = ch - 'a' + 10;
                                        else if (base == 16 && ch >= 'A' && ch <= 'F') digit = ch - 'A' + 10;
                                        if (digit < 0 || val > 0x10ffff) { ok = false; break; }
                                        val = val * std::uint32_t(base) + std::uint32_t(digit);
                                    }
                                    if (ok && val <= 0x10ffff && !(val >= 0xd800 && val <= 0xdfff)) {
                                        cp = val;
                                        known = true;
                                    }
                                }
                            }
                            if (known) {
                                emit_cp(cp, p);
                                p = semi + 1;
                                continue;
                            }
                        }
                    }
                    push_byte(s[p], p);
                    ++p;
                }
            }
            i = e;
            continue;
        }
        if (i + 4 <= s.size() && s.compare(i, 4, "<!--") == 0) {
            auto e = s.find("-->", i + 4);
            i = e == std::string_view::npos ? s.size() : e + 3;
            continue;
        }
        if (i + 2 <= s.size() && (s.compare(i, 2, "<!") == 0 || s.compare(i, 2, "<?") == 0)) {
            auto e = s.find('>', i + 2);
            i = e == std::string_view::npos ? s.size() : e + 1;
            continue;
        }
        std::size_t end = i + 1;
        bool quote = false;
        char q = 0;
        for (; end < s.size(); ++end) {
            char c = s[end];
            if (quote) { if (c == q) quote = false; }
            else if (c == '\'' || c == '"') { quote = true; q = c; }
            else if (c == '>') break;
        }
        if (end == s.size()) break;
        std::size_t p = i + 1;
        const bool closing = p < end && s[p] == '/';
        if (closing) ++p;
        while (p < end && std::isspace(static_cast<unsigned char>(s[p]))) ++p;
        const std::size_t ns = p;
        while (p < end && !std::isspace(static_cast<unsigned char>(s[p])) && s[p] != '/' && s[p] != '>') ++p;
        std::string tag = elem_name(lower_copy(std::string(s.substr(ns, p - ns))));
        const bool self = !closing && end > i + 1 && s[end - 1] == '/';
        if (!tag.empty()) {
            if (search_hidden(tag)) {
                if (!closing && !self) {
                    ++hidden_depth;
                    hidden_stack.push_back(tag);
                } else if (closing && hidden_depth > 0) {
                    for (std::size_t k = hidden_stack.size(); k > 0; --k) {
                        if (hidden_stack[k - 1] == tag) {
                            hidden_stack.resize(k - 1);
                            hidden_depth = int(hidden_stack.size());
                            break;
                        }
                    }
                }
            } else if (hidden_depth == 0 && search_block(tag)) {
                pending_space = !text.empty();
            }
        }
        i = end + 1;
    }
}

std::vector<SearchHit> Book::search(const std::string& query, std::size_t limit) const {
    std::vector<SearchHit> hits;
    if (query.empty() || limit == 0) return hits;
    const auto needle = lower_copy(query);
    std::string text;
    std::vector<std::size_t> sources;
    for (std::size_t spine = 0; spine < spine_.size() && hits.size() < limit; ++spine) {
        const auto& item = spine_[spine];
        if (item.media_type.find("html") == std::string::npos) continue;
        try {
            const auto bytes = read_resource_text(item, int(spine));
            const std::string_view xhtml(reinterpret_cast<const char*>(bytes.data()), bytes.size());
            // First pass without source-offset vector (zero 8x memory on non-matching chapters).
            stream_search_text(xhtml, text, nullptr);
            if (text.empty()) continue;
            const auto hay = lower_copy(text);
            std::size_t at = hay.find(needle);
            if (at == std::string::npos) continue;
            // Chapter matched: compute exact source offsets once for this chapter.
            stream_search_text(xhtml, text, &sources);
            const auto hay2 = lower_copy(text);
            at = 0;
            while (hits.size() < limit) {
                at = hay2.find(needle, at);
                if (at == std::string::npos) break;
                SearchHit hit;
                hit.spine = int(spine);
                hit.offset = at < sources.size() ? sources[at] : 0;
                hit.snippet = snippet_around(text, at, needle.size());
                hits.push_back(std::move(hit));
                at += needle.size();
            }
        } catch (const std::exception&) {
        }
    }
    return hits;
}

std::string Book::text_around(int spine, std::size_t offset, std::size_t limit) const {
    if (spine < 0 || std::size_t(spine) >= spine_.size() || limit == 0) return {};
    const auto& item = spine_[std::size_t(spine)];
    if (item.media_type.find("html") == std::string::npos) return {};
    try {
        const auto bytes = read_resource_text(item, int(spine));
        std::string xhtml(bytes.begin(), bytes.end());
        auto parsed = epub::parse_xhtml(xhtml);
        if (!parsed.root) return {};
        std::string text;
        std::vector<std::size_t> sources;
        bool pending_space = false;
        collect_search_text(*parsed.root, text, sources, pending_space);
        if (text.empty()) return {};
        // First character at or after the requested source offset.
        std::size_t at = 0;
        while (at < sources.size() && sources[at] <= offset) ++at;
        if (at >= text.size()) at = text.size() - 1;
        auto boundary = [](const std::string& value, std::size_t index) {
            const std::string markers = "。．！？!?\n.";
            return markers.find(value[index]) != std::string::npos;
        };
        std::size_t begin = at;
        while (begin > 0 && at - begin < limit / 2 && !boundary(text, begin - 1)) --begin;
        std::size_t end = at;
        while (end < text.size() && end - begin < limit && !boundary(text, end)) ++end;
        if (end < text.size()) ++end; // keep the sentence mark
        // The whitespace-collapse pass duplicated one source offset per
        // *byte*, so a mid-character offset can land between bytes; snap to
        // code point boundaries before returning (callers hand this to JNI,
        // which aborts on invalid Modified UTF-8).
        while (begin < end && (static_cast<unsigned char>(text[begin]) & 0xc0) == 0x80) ++begin;
        while (end < text.size() && end > begin &&
               (static_cast<unsigned char>(text[end]) & 0xc0) == 0x80) --end;
        while (begin < end && text[begin] == ' ') ++begin;
        while (end > begin && text[end - 1] == ' ') --end;
        return text.substr(begin, end - begin);
    } catch (const std::exception&) {
        return {};
    }
}
std::string Book::text_range(int spine, std::size_t begin, std::size_t end) const {
    if (spine < 0 || std::size_t(spine) >= spine_.size() || end <= begin) return {};
    const auto& item = spine_[std::size_t(spine)];
    if (item.media_type.find("html") == std::string::npos) return {};
    try {
        const auto bytes = read_resource_text(item, int(spine));
        std::string xhtml(bytes.begin(), bytes.end());
        auto parsed = epub::parse_xhtml(xhtml);
        if (!parsed.root) return {};
        std::string text;
        std::vector<std::size_t> sources;
        bool pending_space = false;
        collect_search_text(*parsed.root, text, sources, pending_space);
        std::size_t first = 0;
        while (first < sources.size() && sources[first] <= begin) ++first;
        std::size_t last = first;
        while (last < sources.size() && sources[last] <= end) ++last;
        if (first >= text.size()) return {};
        while (first < last && (static_cast<unsigned char>(text[first]) & 0xc0) == 0x80) ++first;
        while (last > first && last <= text.size() &&
               (static_cast<unsigned char>(text[last - 1]) & 0xc0) == 0x80) --last;
        return text.substr(first, last - first);
    } catch (const std::exception&) {
        return {};
    }
}

std::pair<std::size_t, std::size_t> Book::word_range(int spine, std::size_t offset) const {
    if (spine < 0 || std::size_t(spine) >= spine_.size()) return {offset, offset};
    const auto& item = spine_[std::size_t(spine)];
    if (item.media_type.find("html") == std::string::npos) return {offset, offset};
    try {
        const auto bytes = read_resource_text(item, int(spine));
        std::string xhtml(bytes.begin(), bytes.end());
        auto parsed = epub::parse_xhtml(xhtml);
        if (!parsed.root) return {offset, offset};
        std::string text;
        std::vector<std::size_t> sources;
        bool pending_space = false;
        collect_search_text(*parsed.root, text, sources, pending_space);
        if (text.empty()) return {offset, offset};
        std::size_t at = 0;
        while (at < sources.size() && sources[at] <= offset) ++at;
        if (at >= text.size()) at = text.size() - 1;
        const auto boundary = [&text](std::size_t pos) {
            const unsigned char c = static_cast<unsigned char>(text[pos]);
            if (c < 0x80) return std::isspace(c) || std::strchr(".,!?;:\"'()[]", char(c)) != nullptr;
            static const char* marks[] = {"。", "、", "！", "？", "「", "」", "『", "』",
                                          "…", "―", "（", "）", "　", "：", "；"};
            for (const char* mark : marks) {
                const auto length = std::strlen(mark);
                if (text.compare(pos, length, mark) == 0) return true;
            }
            return false;
        };
        // `sources[i]` is the byte just past character i, so a character starts
        // at the previous entry (or one before its end at the very beginning).
        const auto start_at = [&sources](std::size_t i) -> std::size_t {
            if (sources.empty()) return 0;
            if (i >= sources.size()) return sources.back();
            return i == 0 ? (sources[0] > 0 ? sources[0] - 1 : 0) : sources[i - 1];
        };
        const auto end_at = [&sources](std::size_t i) -> std::size_t {
            return i < sources.size() ? sources[i] : sources.back();
        };
        std::size_t left = at;
        std::size_t right = at + 1;
        while (left > 0 && !boundary(left - 1)) --left;
        while (right < text.size() && !boundary(right)) ++right;
        while (left < right && std::isspace(static_cast<unsigned char>(text[left]))) ++left;
        while (right > left && std::isspace(static_cast<unsigned char>(text[right - 1]))) --right;
        if (right <= left) return {offset, offset};
        const std::size_t begin = start_at(left);
        const std::size_t end = end_at(right - 1);
        return {begin, std::max(begin + 1, end)};
    } catch (const std::exception&) {
        return {offset, offset};
    }
}
} // namespace native_epub
