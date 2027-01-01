#include "layout.hpp"
#include "style.hpp"
#include "font_engine.hpp"
#include <algorithm>
#include <cstdint>
#include <cmath>
#include <cctype>
#include <map>
#include <sstream>
#include <unordered_set>
#include <string_view>
namespace epub {
namespace {
std::size_t utf8_next(const std::string& s,std::size_t i){unsigned char c=s[i];std::size_t n=c<0x80?1:(c&0xe0)==0xc0?2:(c&0xf0)==0xe0?3:(c&0xf8)==0xf0?4:1;return std::min(s.size(),i+n);}
void visit(const Node& n,LayoutResult& out,double w,double h,double& x,double& y,WritingMode inherited,double size,bool& paragraph_seen){if(n.kind==Node::Kind::element){if(n.tag=="head"||n.tag=="style"||n.tag=="script"||n.tag=="title")return;auto st=style_of(n);if(!st.display)return;inherited=st.writing;size=st.font_size;if(n.tag=="p"){if(paragraph_seen){if(inherited==WritingMode::horizontal_tb)y+=size*1.4;else x+=inherited==WritingMode::vertical_rl?-(size+st.margin_top):size+st.margin_top;}if(inherited==WritingMode::horizontal_tb){x=0;y+=st.margin_top;}else{y=0;if(!paragraph_seen&&inherited==WritingMode::vertical_rl)x=w-size;}paragraph_seen=true;}if(n.tag=="br"){if(inherited==WritingMode::horizontal_tb){x=0;y+=size*1.4;}else{y=0;x+=inherited==WritingMode::vertical_rl?-size:size;}return;}if(n.tag=="img"){out.diagnostics.push_back("image metadata retained; image drawing is not implemented");return;}}
 if(n.kind==Node::Kind::text){std::size_t i=0;while(i<n.text.size()){auto j=utf8_next(n.text,i);auto src_a=n.text_source_map.size()>j?n.text_source_map[i]:n.source_begin+i;auto src_b=n.text_source_map.size()>j?n.text_source_map[j]:n.source_begin+j;if(n.text[i]=='\r'||n.text[i]=='\n'){if(inherited==WritingMode::horizontal_tb){x=0;y+=size*1.4;}else{y=0;x+=inherited==WritingMode::vertical_rl?-size:size;}i=j;continue;}if(n.text[i]==' '||n.text[i]=='\t'){if(inherited==WritingMode::horizontal_tb)x+=size*0.34;else y+=size;i=j;continue;}if(inherited==WritingMode::horizontal_tb){if(x+size>w){x=0;y+=size*1.4;}out.fragments.push_back({{x,y,size*0.62,size},src_a,src_b,Writing::horizontal,false,{}});x+=size*0.62;}else{if(y+size>h){y=0;x+=inherited==WritingMode::vertical_rl?-size:size;}out.fragments.push_back({{x,y,size,size},src_a,src_b,Writing::vertical,false,{}});y+=size;}i=j;}return;}
 for(const auto& c:n.children)visit(*c,out,w,h,x,y,inherited,size,paragraph_seen);
}
}
LayoutResult layout_document(const Node& root,double width,double height){clear_style_cache();LayoutResult r;double x=0,y=0;bool paragraph_seen=false;visit(root,r,width,height,x,y,WritingMode::horizontal_tb,16,paragraph_seen);r.diagnostics.push_back("geometry uses estimated advances; font shaping and raster rendering are not implemented");return r;}

namespace {
bool hidden_tag(const std::string& tag){return tag=="head"||tag=="style"||tag=="script"||tag=="title"||tag=="rt"||tag=="rp"||tag=="rtc";}
bool ascii_space(char c){return c==' '||c=='\t'||c=='\r'||c=='\n'||c=='\f';}
bool whitespace(const std::string& s){return !s.empty()&&std::all_of(s.begin(),s.end(),[](unsigned char c){return ascii_space(char(c));});}
bool ideographic_space(const std::string& s){return s=="\xE3\x80\x80";}
std::uint32_t first_codepoint(std::string_view s){
  if(s.empty())return 0;
  const unsigned char c0=static_cast<unsigned char>(s[0]);
  if(c0<0x80)return c0;
  if((c0&0xe0)==0xc0&&s.size()>=2)return std::uint32_t((c0&0x1f)<<6)|(static_cast<unsigned char>(s[1])&0x3f);
  if((c0&0xf0)==0xe0&&s.size()>=3)return std::uint32_t((c0&0x0f)<<12)|(std::uint32_t(static_cast<unsigned char>(s[1])&0x3f)<<6)|(static_cast<unsigned char>(s[2])&0x3f);
  if((c0&0xf8)==0xf0&&s.size()>=4)return std::uint32_t((c0&0x07)<<18)|(std::uint32_t(static_cast<unsigned char>(s[1])&0x3f)<<12)|(std::uint32_t(static_cast<unsigned char>(s[2])&0x3f)<<6)|(static_cast<unsigned char>(s[3])&0x3f);
  return 0;
}
bool space_separator(std::uint32_t cp){
  return cp==0x00a0||cp==0x1680||(cp>=0x2000&&cp<=0x200a)||cp==0x2028||cp==0x2029||
         cp==0x202f||cp==0x205f||cp==0x3000;
}
std::uint32_t last_codepoint(std::string_view s){
  if(s.empty())return 0;
  std::size_t i=s.size()-1;
  while(i>0&&(static_cast<unsigned char>(s[i])&0xc0)==0x80)--i;
  return first_codepoint(s.substr(i));
}
// Kinsoku: characters that may not begin a line/column.
bool line_start_prohibited(std::uint32_t cp){
  switch(cp){
    case 0x0021: case 0x0025: case 0x0029: case 0x002c: case 0x002e:
    case 0x003a: case 0x003b: case 0x003f: case 0x005d: case 0x007d:
    case 0x00bb: case 0x2019: case 0x201d: case 0x203a: case 0x2026:
    case 0x2025: case 0x3001: case 0x3002: case 0x3005: case 0x3009:
    case 0x060c: case 0x061b: case 0x061f: case 0x066a: // Arabic ، ؛ ؟ ٪ may not begin a line
    case 0x300b: case 0x300d: case 0x300f: case 0x3011: case 0x3015:
    case 0x3017: case 0x3019: case 0x301b: case 0x301f: case 0x30fb:
    case 0x30fc: case 0xff01: case 0xff09: case 0xff0c: case 0xff0e:
    case 0xff1a: case 0xff1b: case 0xff1f: case 0xff3d: case 0xff5d:
      return true;
    default: break;
  }
  // Small kana, iteration marks and prolonged sound marks cannot start a line.
  switch(cp){
    case 0x3041: case 0x3043: case 0x3045: case 0x3047: case 0x3049:
    case 0x3063: case 0x3083: case 0x3085: case 0x3087: case 0x308e:
    case 0x3095: case 0x3096: case 0x309d: case 0x309e:
    case 0x30a1: case 0x30a3: case 0x30a5: case 0x30a7: case 0x30a9:
    case 0x30c3: case 0x30e3: case 0x30e5: case 0x30e7: case 0x30ee:
    case 0x30f5: case 0x30f6: case 0x30fd: case 0x30fe:
      return true;
    default:
      return cp>=0x31f0&&cp<=0x31ff;
  }
}
// Kinsoku & UAX #14 OP: opening punctuation that may not end a line/column.
// Includes German („ ‚) and Spanish (¿ ¡) opening marks per UAX #14.
bool line_end_prohibited(std::uint32_t cp){
  switch(cp){
    case 0x0028: case 0x005b: case 0x007b: case 0x00a1: case 0x00ab: case 0x00bf:
    case 0x2018: case 0x201a: case 0x201c: case 0x201e: case 0x2039:
    case 0x3008: case 0x300a: case 0x300c: case 0x300e: case 0x3010:
    case 0x3014: case 0x3016: case 0x3018: case 0x301a: case 0x301d:
    case 0xff08: case 0xff3b: case 0xff5b:
      return true;
    default: return false;
  }
}
// UAX #14 class GL (Glue / Non-breaking, LB12/LB12a): prohibits breaks on both
// sides (NBSP, non-breaking hyphen, French NNBSP, Word Joiner, ZWNBSP).
bool is_non_breaking_glue(std::uint32_t cp){
  return cp==0x00a0||cp==0x2011||cp==0x202f||cp==0x2060||cp==0xfeff;
}
// UAX #14 ID + Hangul H2/H3 / CSS Text 3 §5.2: exact CJK + Hangul ranges that
// allow character/syllable line breaks under `word-break: normal` (suppressed
// under `word-break: keep-all`). Does NOT include 3-byte Latin/Vietnamese
// (U+1E00..U+1EFF), Indic, Greek Extended, or curly quotes/NNBSP.
bool is_cjk_or_hangul_breakable(std::uint32_t cp){
  return (cp>=0x2e80&&cp<=0x2fff)||
         (cp>=0x3001&&cp<=0x31ff)||
         (cp>=0x3200&&cp<=0x9fff)||
         (cp>=0xac00&&cp<=0xd7a3)||
         (cp>=0xf900&&cp<=0xfaff)||
         (cp>=0xfe10&&cp<=0xfe1f)||
         (cp>=0xfe30&&cp<=0xfe4f)||
         (cp>=0xff01&&cp<=0xff60)||
         (cp>=0xffe0&&cp<=0xffe6)||
         (cp>=0x20000&&cp<=0x3ffff);
}
bool direct_text(const Node& n){for(const auto& c:n.children)if(c->kind==Node::Kind::text&&!whitespace(c->text))return true;return false;}
bool inline_tag(const std::string& tag){
  static const char* const tags[]={"span","a","em","strong","b","i","u","s","small","sub","sup",
    "code","abbr","cite","q","dfn","mark","time","data","var","samp","kbd","ins","del","ruby","rt","rp","rtc","br","wbr"};
  for(const char* t:tags)if(tag==t)return true;
  return false;
}
bool block_start(const Node& n,const ComputedStyle& st){
  if(st.display_mode==3||st.display_mode==4)return false; // display:inline / inline-block
  if(st.display_mode==2)return true;  // display:block
  static const char* const tags[]={"p","h1","h2","h3","h4","h5","h6","blockquote","li","dt","dd","pre","figure","figcaption","tr","hr"};
  for(const char* t:tags)if(n.tag==t)return true;
  // Block containers with their own text (div, section, article, ...) or explicit
  // box styling (background, border, padding, margin, float, clear, width) start a block.
  if(n.tag=="td"||n.tag=="th")return false;
  if(inline_tag(n.tag))return false;
  return direct_text(n)||
         (st.background_color&0xffu)!=0||(st.background_gradient_color&0xffu)!=0||
         st.border_left>0||st.border_right>0||st.border_top>0||st.border_bottom>0||
         st.padding_left>0||st.padding_right>0||st.padding_top>0||st.padding_bottom>0||
         st.margin_left!=0||st.margin_right!=0||st.margin_top!=0||st.margin_bottom!=0||
         st.float_mode!=0||st.clear_mode!=0||st.width>=0||st.max_width>=0||
         st.break_before!=0||st.break_after!=0||st.break_inside!=0;
}
std::size_t map_at(const Node& n,std::size_t i){return n.text_source_map.size()>i?n.text_source_map[i]:n.source_begin+i;}
std::string lowercase(std::string s){for(char&c:s)c=char(std::tolower((unsigned char)c));return s;}
bool parse_length(const std::string& text,double font_size,double& value,bool& percent){
  const std::string t=lowercase(text);
  std::size_t first=t.find_first_not_of(" \t\r\n");
  if(first==std::string::npos)return false;
  const std::string trimmed=t.substr(first,t.find_last_not_of(" \t\r\n")-first+1);
  if(trimmed=="auto"||trimmed=="none"||trimmed=="normal")return false;
  percent=trimmed.find('%')!=std::string::npos;
  std::size_t used=0;
  try{value=std::stod(trimmed,&used);}catch(...){return false;}
  const std::string unit=trimmed.substr(used);
  if(percent)return true;
  if(unit.rfind("em",0)==0)value*=font_size;
  else if(unit.rfind("rem",0)==0)value*=16.0;
  else if(unit.rfind("pt",0)==0)value*=96.0/72.0;
  else if(unit.rfind("pc",0)==0)value*=16.0;
  else if(unit.rfind("in",0)==0)value*=96.0;
  else if(unit.rfind("cm",0)==0)value*=96.0/2.54;
  else if(unit.rfind("mm",0)==0)value*=96.0/25.4;
  else if(unit.rfind("q",0)==0)value*=96.0/101.6;
  return true;
}

struct Cluster {
  double advance{};
  std::size_t begin{},end{};
  std::size_t src_begin{},src_end{};
  std::string text;
  std::vector<text::Glyph> glyphs;
  bool space{};
  bool overhang_space{};
  bool wide{};
};

bool line_break_allowed(const std::vector<Cluster>& clusters,std::size_t index,int line_break,
                           int word_break){
  if(index+1>=clusters.size())return false;
  if(line_break==3)return true;
  if(clusters[index].space){
    // A space is a break opportunity, but it must not leave an opening bracket
    // at the end of the previous line or a closing mark at the start of the
    // next one.
    std::size_t prev=index;
    while(prev>0&&clusters[prev-1].space)--prev;
    if(prev>0&&line_end_prohibited(last_codepoint(clusters[prev-1].text)))return false;
    std::size_t next=index+1;
    while(next<clusters.size()&&clusters[next].space)++next;
    if(next<clusters.size()&&line_start_prohibited(first_codepoint(clusters[next].text)))return false;
    return true;
  }
  if(is_non_breaking_glue(last_codepoint(clusters[index].text)))return false;
  if(is_non_breaking_glue(first_codepoint(clusters[index+1].text)))return false;
  if(line_end_prohibited(last_codepoint(clusters[index].text)))return false;
  // Look past collapsible whitespace so wrapping before a space/newline does
  // not skip the space at the new line start and strand closing punctuation.
  {
    std::size_t next=index+1;
    while(next<clusters.size()&&clusters[next].space)++next;
    if(next<clusters.size()&&line_start_prohibited(first_codepoint(clusters[next].text)))return false;
  }
  if(word_break==1)return true;
  if(!clusters[index].wide&&!clusters[index+1].wide)return false;
  if(word_break==2&&clusters[index].wide&&clusters[index+1].wide)return false;
  return true;
}

// Whether the unbreakable unit starting at `from` fits on one empty line. Used
// by overflow-wrap: break-word to decide between moving the unit and breaking
// inside it. Stops at spaces or legal CJK break boundaries so Japanese
// paragraphs with no spaces are not treated as one giant unbreakable word.
bool word_fits(const std::vector<Cluster>& clusters,std::size_t from,double limit,int word_break=0){
  double total=0;
  for(std::size_t i=from;i<clusters.size();++i){
    if(i>from&&clusters[i].space)break;
    total+=clusters[i].advance;
    if(total>limit)return false;
    if(line_break_allowed(clusters,i,0,word_break))break;
  }
  return true;
}

// A short ASCII run (numbers, years, abbreviations) eligible for
// text-combine-upright in vertical text.
bool combine_candidate(const Cluster& c){
  if(c.text.empty()||c.text.size()>8||c.space)return false;
  bool alnum=false;
  for(const unsigned char ch:c.text){
    if(ch<0x20||ch>0x7e)return false;
    if(std::isalnum(ch))alnum=true;
  }
  return alnum;
}

// Whitespace (including source newlines) collapses to a single advance and the
// book's <br> elements remain the only hard breaks, matching HTML text flow.
double space_advance(text::FontFace& face,text::Direction direction,double size){
  const double advance=face.space_advance(direction);
  return advance>0?advance:size*0.28;
}

std::vector<Cluster> build_clusters_text(const std::string& text,const std::vector<std::size_t>& source,
                                         text::FontFace& face,text::Direction direction,double size,
                                         double letter_spacing=0,double word_spacing=0,
                                         const FallbackFontLookup* fallback=nullptr,
                                         bool bold=false,bool italic=false){
  std::vector<Cluster> clusters;
  if(text.empty())return clusters;
  const auto glyphs=face.shape(text,direction);
  const double space=space_advance(face,direction,size);
  for(std::size_t i=0;i<glyphs.size();){
    std::size_t j=i+1;while(j<glyphs.size()&&glyphs[j].cluster_begin==glyphs[i].cluster_begin&&glyphs[j].cluster_end==glyphs[i].cluster_end)++j;
    const std::size_t a=glyphs[i].cluster_begin,b=glyphs[i].cluster_end;
    if(a>=text.size()||b<=a||b>text.size())throw std::runtime_error("font shaper returned invalid cluster range");
    if(source.size()<text.size()+1)throw std::runtime_error("text source map is too short");
    Cluster c;
    c.begin=a;c.end=b;c.src_begin=source[a];c.src_end=source[b];
    c.text=text.substr(a,b-a);
    // CSS Text 3 §4.1.1: U+3000 (ideographic space) is non-collapsible and
    // must be preserved at paragraph start (standard Japanese indentation).
    const bool is_ideographic_sp=ideographic_space(c.text);
    c.space=whitespace(c.text);
    c.overhang_space=c.space||is_ideographic_sp||space_separator(first_codepoint(c.text));
    {
      const std::uint32_t cp=first_codepoint(c.text);
      c.wide=!c.space&&is_cjk_or_hangul_breakable(cp);
    }
    bool any_missing=false;
    for(std::size_t k=i;k<j;++k)if(glyphs[k].missing){any_missing=true;break;}
    if(any_missing&&fallback&&*fallback&&!c.space){
      const std::uint32_t cp=first_codepoint(c.text);
      if(cp==0xfe0eu||cp==0xfe0fu){
        // Drop standalone variation selectors cleanly with zero advance.
        i=j;continue;
      }
      const auto fb=(*fallback)(c.text,size,bold,italic);
      if(fb.first&&fb.second>0){
        const auto fb_glyphs=fb.first->shape(c.text,direction);
        bool fb_ok=!fb_glyphs.empty();
        for(const auto& fg:fb_glyphs)if(fg.missing){fb_ok=false;break;}
        if(fb_ok){
          for(auto fg:fb_glyphs){
            fg.fallback_slot=fb.second;
            c.advance+=std::abs(direction==text::Direction::Vertical?fg.y_advance:fg.x_advance);
            c.glyphs.push_back(fg);
          }
          c.advance+=c.space?word_spacing:letter_spacing;
          clusters.push_back(std::move(c));
          i=j;
          continue;
        }
      }
    }
    for(std::size_t k=i;k<j;++k){
      c.advance+=std::abs(direction==text::Direction::Vertical?glyphs[k].y_advance:glyphs[k].x_advance);
      c.glyphs.push_back(glyphs[k]);
    }
    if(is_ideographic_sp&&c.advance<=0)c.advance=size;
    if(c.space&&c.advance<=0)c.advance=space;
    if(c.text=="\t")c.advance=size;
    c.advance+=c.space?word_spacing:letter_spacing;
    clusters.push_back(std::move(c));
    i=j;
  }
  if(direction==text::Direction::HorizontalRTL){
    // HarfBuzz returns glyphs in visual order for RTL; reverse back to logical
    // order so line wrapping runs in logical reading order (UAX #9 L2).
    // Embedded LTR runs are reordered per wrapped line right before placement.
    std::reverse(clusters.begin(),clusters.end());
  }
  return clusters;
}

std::vector<Cluster> build_clusters(const Node& n,text::FontFace& face,text::Direction direction,double size,double letter_spacing=0,double word_spacing=0,int text_transform=0,const FallbackFontLookup* fallback=nullptr,bool bold=false,bool italic=false){
  std::vector<std::size_t> source(n.text.size()+1);
  for(std::size_t i=0;i<=n.text.size();++i)source[i]=map_at(n,i);
  if(text_transform==0)
    return build_clusters_text(n.text,source,face,direction,size,letter_spacing,word_spacing,fallback,bold,italic);
  std::string transformed=n.text;
  bool word_start=true;
  for(char& ch:transformed){
    const unsigned char uc=static_cast<unsigned char>(ch);
    if(uc<128){
      if(text_transform==1){
        ch=char(std::toupper(uc));
      }else if(text_transform==2){
        ch=char(std::tolower(uc));
      }else if(text_transform==3){
        if(std::isalpha(uc)){
          if(word_start)ch=char(std::toupper(uc));
          word_start=false;
        }else{
          word_start=!std::isdigit(uc);
        }
      }
    }else if(text_transform==3){
      word_start=false;
    }
  }
  return build_clusters_text(transformed,source,face,direction,size,letter_spacing,word_spacing,fallback,bold,italic);
}

struct FloatRect {
  bool right{};
  double left_edge{}, right_edge{}, top{}, bottom{};
};

struct Flow { double x{},y{}; bool paragraph_seen{}, clipped{}; double last_line{}, extra{}, line_mult{}, last_space{}; double page_w{},page_h{}; double font_scale{1.0}; double css_px_scale{1.0}; std::uint32_t text_color{}; bool has_text_color{}; bool snap_pages{}; int block{}; double prev_block_end_margin{}; double inline_limit{}; double line_start_x{}, line_start_y{};
  // Tallest inline box / ascent on the current line or column. Mixed-size
  // inline content (drop caps, big numerals) shares one line box, so later
  // text nodes must not shrink it back to their own size.
  double cur_line_height{}, cur_line_ascent{}, cur_line_half_lead{}, cur_column_width{};
  // Fragment range [begin, end) of the most recently emitted ruby chunk so
  // cross-node kinsoku can move the base and its annotation as one unit.
  std::size_t last_ruby_begin{}, last_ruby_end{};
  // Whether anything has been laid out on the current line/column. Block
  // starts and <br> use it to avoid advancing past an already-empty line
  // (the <p><br></p> spacer double-advance).
  bool line_has_content{};
  // Nodes whose subtree contains <ruby>, computed once per layout; asking
  // per block re-walked whole subtrees.
  const std::unordered_set<const Node*>* ruby_nodes{};
  // Paragraph direction for horizontal flow: flow.x then tracks the right pen.
  bool rtl_line{};
  double pending_indent{};
  // Accumulated inline-start offset (margin+padding+border) from ancestor
  // block containers. A leaf block's lines start inside its containers'
  // content boxes, e.g. Calibre's hanging-indent trick (container
  // padding-top 6em + text-indent -6em) only composes if this carries.
  double container_inline{};
  double container_inline_end{}; // 0 = full viewport width
  bool in_float{};
  std::vector<FloatRect> floats;
  const FamilyFontLookup* family_lookup{};
  const FallbackFontLookup* fallback_lookup{};
  std::string font_family;

  double float_left_at(double y0, double h0, double base_left) const {
    double res = base_left;
    const double y1 = y0 + std::max(1.0, h0);
    for (const auto& f : floats) {
      if (!f.right && y0 < f.bottom - 0.01 && y1 > f.top + 0.01)
        res = std::max(res, f.right_edge);
    }
    return res;
  }
  double float_right_at(double y0, double h0, double base_right) const {
    double res = base_right;
    const double y1 = y0 + std::max(1.0, h0);
    for (const auto& f : floats) {
      if (f.right && y0 < f.bottom - 0.01 && y1 > f.top + 0.01)
        res = std::min(res, f.left_edge);
    }
    return res;
  }
  double next_float_bottom(double y0, double h0) const {
    double best = 1e18;
    const double y1 = y0 + std::max(1.0, h0);
    for (const auto& f : floats) {
      if (y0 < f.bottom - 0.01 && y1 > f.top + 0.01)
        best = std::min(best, f.bottom);
    }
    return best < 1e17 ? best : y1;
  }
  void clear_floats(int clear_mode) {
    if (!clear_mode) return;
    double target = y;
    for (const auto& f : floats) {
      if (clear_mode == 3 || (clear_mode == 1 && !f.right) || (clear_mode == 2 && f.right))
        target = std::max(target, f.bottom);
    }
    if (target > y) { y = target; line_has_content = false; }
  }
};

inline text::FontFace& face_for(const Flow& flow,const FontLookup& lookup,double px,bool bold,bool italic){
  if(flow.family_lookup&&*flow.family_lookup)return (*flow.family_lookup)(flow.font_family,px,bold,italic);
  return lookup(px,bold,italic);
}

// Keep a line inside one page instead of letting pagination clip it at the
// boundary. Only active when the caller renders page slices.
void snap_line_to_page(Flow& flow,WritingMode mode,double line){
  if(!flow.snap_pages||mode!=WritingMode::horizontal_tb||flow.page_h<=0)return;
  const double bottom=(std::floor(flow.y/flow.page_h)+1.0)*flow.page_h;
  if(flow.y>0.0&&flow.y+line>bottom+1e-6)flow.y=bottom;
}

struct RubyText {
  std::string text;
  std::vector<std::size_t> source; // decoded byte boundary -> original source byte
  bool explicit_base{};
};

void append_ruby_text(const Node& n,RubyText& out){
  if(n.kind==Node::Kind::text){
    const bool first=out.text.empty();
    out.text+=n.text;
    for(std::size_t i=first?0:1;i<=n.text.size();++i)out.source.push_back(map_at(n,i));
    return;
  }
  for(const auto& c:n.children)append_ruby_text(*c,out);
}

void merge_ruby_text(RubyText& into,const RubyText& other){
  if(other.text.empty())return;
  if(into.text.empty()){into=other;return;}
  for(std::size_t i=1;i<other.source.size();++i)into.source.push_back(other.source[i]);
  into.text+=other.text;
}

void trim_ruby_text(RubyText& t){
  std::size_t first=0,last=t.text.size();
  while(first<last&&ascii_space(t.text[first]))++first;
  while(last>first&&ascii_space(t.text[last-1]))--last;
  if(first==0&&last==t.text.size())return;
  t.text=t.text.substr(first,last-first);
  if(t.source.size()>=last+1)t.source=std::vector<std::size_t>(t.source.begin()+std::ptrdiff_t(first),t.source.begin()+std::ptrdiff_t(last)+1);
  else t.source.clear();
}

void collect_ruby_base(const Node& n,RubyText& out){
  if(n.kind==Node::Kind::text){append_ruby_text(n,out);return;}
  if(n.tag=="rt"||n.tag=="rp"||n.tag=="rtc")return;
  for(const auto& c:n.children)collect_ruby_base(*c,out);
}

void parse_ruby(const Node& ruby,std::vector<RubyText>& bases,std::vector<RubyText>& anns){
  RubyText base,ann;
  auto flush_base=[&]{if(!base.text.empty()&&!whitespace(base.text))bases.push_back(std::move(base));base={};};
  auto flush_ann=[&]{if(!ann.text.empty()&&!whitespace(ann.text))anns.push_back(std::move(ann));ann={};};
  for(const auto& c:ruby.children){
    if(c->kind==Node::Kind::text){append_ruby_text(*c,base);continue;}
    if(c->tag=="rp")continue;
    if(c->tag=="rb"){
      flush_base();
      RubyText unit;unit.explicit_base=true;append_ruby_text(*c,unit);
      if(!unit.text.empty() && !whitespace(unit.text))bases.push_back(std::move(unit));
      continue;
    }
    if(c->tag=="rt"){
      // Hidden annotations are skipped.
      if(!style_of(*c).display)continue;
      flush_base();
      RubyText unit;append_ruby_text(*c,unit);
      anns.push_back(std::move(unit));
      continue;
    }
    if(c->tag=="rbc"){
      flush_base();
      RubyText pending;
      for(const auto& d:c->children){
        if(d->kind==Node::Kind::element&&d->tag=="rb"){
          if(!pending.text.empty() && !whitespace(pending.text)){pending.explicit_base=true;bases.push_back(std::move(pending));pending={};}
          RubyText unit;unit.explicit_base=true;append_ruby_text(*d,unit);
          if(!unit.text.empty() && !whitespace(unit.text))bases.push_back(std::move(unit));
        }else append_ruby_text(*d,pending);
      }
      if(!pending.text.empty() && !whitespace(pending.text)){pending.explicit_base=true;bases.push_back(std::move(pending));}
      continue;
    }
    if(c->tag=="rtc"){
      flush_base();
      RubyText pending;
      for(const auto& d:c->children){
        if(d->kind==Node::Kind::element&&d->tag=="rt"){
          if(!style_of(*d).display)continue;
          if(!pending.text.empty() && !whitespace(pending.text))anns.push_back(std::move(pending));
          pending={};
          RubyText unit;append_ruby_text(*d,unit);
          anns.push_back(std::move(unit));
        }else append_ruby_text(*d,pending);
      }
      if(!pending.text.empty() && !whitespace(pending.text))anns.push_back(std::move(pending));
      continue;
    }
    append_ruby_text(*c,base);
  }
  flush_base();flush_ann();
}

struct RubyPair { RubyText base; RubyText ann; bool has_annotation{}; };

std::vector<RubyPair> pair_ruby(std::vector<RubyText>& bases,std::vector<RubyText>& anns){
  std::vector<RubyPair> pairs;
  if(bases.empty())return pairs;
  if(anns.size()==bases.size()){
    for(std::size_t i=0;i<bases.size();++i)pairs.push_back({std::move(bases[i]),std::move(anns[i]),true});
    return pairs;
  }
  if(anns.size()==1&&(bases.size()==1||!bases.front().explicit_base)){
    RubyText joined;
    for(auto& b:bases)merge_ruby_text(joined,b);
    pairs.push_back({std::move(joined),std::move(anns.front()),true});
    return pairs;
  }
  if(bases.size()==1){
    RubyText joined;
    for(auto& a:anns)merge_ruby_text(joined,a);
    pairs.push_back({std::move(bases.front()),std::move(joined),true});
    return pairs;
  }
  const std::size_t paired=std::min(bases.size(),anns.size());
  for(std::size_t i=0;i<paired;++i)pairs.push_back({std::move(bases[i]),std::move(anns[i]),true});
  for(std::size_t i=paired;i<bases.size();++i)pairs.push_back({std::move(bases[i]),{},false});
  return pairs;
}

bool subtree_has_visible_text(const Node& n){
  if(n.kind==Node::Kind::text)return !whitespace(n.text);
  for(const auto& c:n.children)if(subtree_has_visible_text(*c))return true;
  return false;
}

// Only visible annotations reserve ruby space.
bool ruby_has_visible_ann(const Node& ruby){
  for(const auto& c:ruby.children){
    if(c->kind!=Node::Kind::element)continue;
    if(c->tag=="rt"&&style_of(*c).display&&subtree_has_visible_text(*c))return true;
    if(c->tag=="rtc")for(const auto& d:c->children){
      if(d->kind==Node::Kind::element&&d->tag=="rt"&&style_of(*d).display&&subtree_has_visible_text(*d))return true;
    }
  }
  return false;
}

bool contains_ruby(const Node& n){
  if(n.kind==Node::Kind::element&&n.tag=="ruby"&&ruby_has_visible_ann(n))return true;
  for(const auto& c:n.children)if(contains_ruby(*c))return true;
  return false;
}

double next_space_advance(const Node& n,double size,const Flow& flow,const FontLookup& lookup,text::Direction direction,bool bold,bool italic){
  if(!n.parent)return 0;
  const auto& siblings=n.parent->children;
  for(std::size_t i=0;i+1<siblings.size();++i){
    if(siblings[i].get()!=&n)continue;
    const Node& next=*siblings[i+1];
    if(next.kind!=Node::Kind::text)return 0;
    auto& face=face_for(flow,lookup,size,bold,italic);
    // Only the leading space run matters; shaping the whole following text
    // node here made ruby-heavy chapters pay for the same text twice.
    std::size_t prefix=0;
    while(prefix<next.text.size()){
      const std::uint32_t cp=first_codepoint(next.text.substr(prefix));
      if(!(ascii_space(char(cp<128?cp:0))&&cp<128||space_separator(cp)))break;
      prefix+=utf8_next(next.text,prefix);
    }
    if(prefix==0)return 0;
    std::vector<std::size_t> source(prefix+1);
    for(std::size_t i=0;i<=prefix;++i)source[i]=map_at(next,i);
    const auto clusters=build_clusters_text(next.text.substr(0,prefix),source,face,direction,size);
    double total=0;
    for(const auto& c:clusters){
      if(!c.overhang_space)break;
      total+=c.advance;
    }
    return total;
  }
  return 0;
}

// Vertical ruby (CSS Ruby 1 §4.4, ruby-position: over = right of the base in
// vertical-rl): the 0.5em annotation occupies the leading between adjacent
// columns (line-height - 1em). The column only widens by the part that does
// not fit, so line-height >= 1.5 keeps the WebView column pitch unchanged.
double vertical_ruby_extra(double size,double line){
  return std::max(0.0,size*0.5-(line-size));
}

std::size_t ruby_base_at(const LayoutResult& out,std::size_t first,double pos){
  for(std::size_t i=first;i<out.fragments.size();++i){
    const auto& f=out.fragments[i];
    if(f.ruby)continue;
    if(pos>=f.bounds.x&&pos<f.bounds.x+f.bounds.width)return i;
    if(pos>=f.bounds.y&&pos<f.bounds.y+f.bounds.height)return i;
  }
  return first;
}

void shaped_ruby(const Node& n,LayoutResult& out,double w,double h,Flow& flow,
                 WritingMode mode,double size,std::uint32_t color,bool bold,bool italic,
                 const std::string& link,const FontLookup& lookup){
  const std::size_t frags_before=out.fragments.size();
  std::vector<RubyText> bases,anns;
  parse_ruby(n,bases,anns);
  for(auto& b:bases)trim_ruby_text(b);
  for(auto& a:anns)trim_ruby_text(a);
  auto pairs=pair_ruby(bases,anns);
  if(pairs.empty()){
    out.diagnostics.push_back("ruby element had no readable base text");
    return;
  }
  const bool horizontal=mode==WritingMode::horizontal_tb;
  double extra=flow.extra;
  if(extra<=0){
    // No visible annotation: no ruby space.
    bool any_ann=false;
    for(const auto& a:anns)if(!a.text.empty())any_ann=true;
    if(any_ann){
      if(horizontal){
        const auto am=face_for(flow,lookup,size*0.5,bold,italic).metrics();
        extra=am.ascent+am.descent+size*0.08;
      }else{
        // CSS Ruby 1 §4.4: annotations sit in the leading between columns and
        // only widen the line box by what does not fit there.
        const double base_line=flow.line_mult>0?flow.line_mult*size:std::max<double>(face_for(flow,lookup,size,bold,italic).metrics().line_height,size*1.15);
        extra=vertical_ruby_extra(size,base_line);
      }
      flow.extra=extra;
    }
  }
  const auto ruby_style=style_of(n);
  const auto& ts=ruby_style;
  color=(flow.has_text_color&&!ruby_style.color_set)?flow.text_color:ruby_style.color;bold=ruby_style.font_weight>=600;italic=ruby_style.italic;
  const bool overhang=ruby_style.ruby_overhang_spaces;
  const int ruby_align=ruby_style.ruby_align;
  const double left_space=overhang?flow.last_space:0;
  flow.last_space=0;
  const auto direction=horizontal?text::Direction::Horizontal:text::Direction::Vertical;
  const double right_space=overhang?next_space_advance(n,size,flow,lookup,direction,bold,italic):0;
  auto& base_face=face_for(flow,lookup,size,bold,italic);
  const auto base_metrics=base_face.metrics();
  const double line=(flow.line_mult>0?flow.line_mult*size:std::max<double>(base_metrics.line_height,size*1.15))+extra;
  const double ann_size=std::max(1.0,size*0.5);
  for(std::size_t pair_index=0;pair_index<pairs.size();++pair_index){
    const auto& pair=pairs[pair_index];
    if(pair.base.text.empty())continue;
    auto base_clusters=build_clusters_text(pair.base.text,pair.base.source,base_face,direction,size,ruby_style.letter_spacing*flow.font_scale,ruby_style.word_spacing*flow.font_scale);
    double base_advance=0;
    for(const auto& c:base_clusters)base_advance+=c.advance;
    double ann_advance=0;
    std::vector<Cluster> ann_clusters;
    bool annotated=pair.has_annotation&&!pair.ann.text.empty();
    if(annotated){
      auto strip=[](std::string s){
        const auto first=s.find_first_not_of(" \t\r\n\f");
        if(first==std::string::npos)return std::string{};
        const auto last=s.find_last_not_of(" \t\r\n\f");
        return s.substr(first,last-first+1);
      };
      if(strip(pair.ann.text)==strip(pair.base.text))annotated=false;
    }
    if(annotated){
      auto& ann_face=face_for(flow,lookup,ann_size,bold,italic);
      ann_clusters=build_clusters_text(pair.ann.text,pair.ann.source,ann_face,direction,ann_size,ruby_style.letter_spacing*flow.font_scale,ruby_style.word_spacing*flow.font_scale);
      for(const auto& c:ann_clusters)ann_advance+=c.advance;
    }
    double envelope=base_advance;
    if(annotated&&ann_advance>base_advance){
      const double excess=ann_advance-base_advance;
      double allowed=0;
      if(overhang){
        if(ruby_align==1){
          if(pair_index+1==pairs.size())allowed+=right_space;
        }else if(ruby_align==2){
          if(pair_index==0)allowed+=left_space;
        }else{
          if(pair_index==0)allowed+=left_space;
          if(pair_index+1==pairs.size())allowed+=right_space;
        }
        allowed=std::min(allowed,excess);
      }
      envelope=base_advance+(excess-allowed);
    }
    const double h_limit=flow.inline_limit>0?flow.inline_limit:w;
    const double v_limit=flow.inline_limit>0?flow.inline_limit:h;
    const double avail=horizontal?std::max(1.0,h_limit-flow.line_start_x):std::max(1.0,v_limit-flow.line_start_y);
    const bool rl=mode==WritingMode::vertical_rl;

    auto emit_chunk=[&](std::size_t b0,std::size_t b1,std::size_t a0,std::size_t a1,bool is_first,bool is_last){
      double cb_adv=0;
      for(std::size_t i=b0;i<b1;++i)cb_adv+=base_clusters[i].advance;
      double ca_adv=0;
      const bool has_ann=annotated&&a1>a0;
      for(std::size_t i=a0;i<a1;++i)ca_adv+=ann_clusters[i].advance;
      double c_env=cb_adv;
      if(has_ann&&ca_adv>cb_adv){
        const double excess=ca_adv-cb_adv;
        double allowed=0;
        if(overhang){
          if(ruby_align==1){
            if(is_last&&pair_index+1==pairs.size())allowed+=right_space;
          }else if(ruby_align==2){
            if(is_first&&pair_index==0)allowed+=left_space;
          }else{
            if(is_first&&pair_index==0)allowed+=left_space;
            if(is_last&&pair_index+1==pairs.size())allowed+=right_space;
          }
          allowed=std::min(allowed,excess);
        }
        c_env=cb_adv+(excess-allowed);
      }
      if(horizontal){
        if(flow.x>flow.line_start_x+0.01&&flow.x+c_env>h_limit+0.01){
          flow.x=flow.line_start_x;
          flow.y+=std::max(flow.cur_line_height,line);
          flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_column_width=0;
        }
        snap_line_to_page(flow,mode,line);
        const double start=flow.x+(ruby_align==1?0.0:ruby_align==2?c_env-cb_adv:(c_env-cb_adv)*0.5);
        const double baseline=flow.y+extra+base_metrics.ascent;
        const std::size_t first_base=out.fragments.size();
        double pen=start;
        for(std::size_t i=b0;i<b1;++i){
          const auto& c=base_clusters[i];
          if(!c.space){
            Fragment f{{pen,flow.y,c.advance,line},c.src_begin,c.src_end,Writing::horizontal,false,{}};
            f.block=flow.block;f.text=c.text;f.font_size=size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
            double gx=pen;
            for(const auto& g:c.glyphs){
              f.glyphs.push_back({g.id,gx+g.x_offset,baseline-g.y_offset,g.missing,g.fallback_slot});
              gx+=g.x_advance;
            }
            out.fragments.push_back(std::move(f));
          }
          pen+=c.advance;
        }
        if(has_ann){
          auto& ann_face=face_for(flow,lookup,ann_size,bold,italic);
          const auto am=ann_face.metrics();
          const double ann_baseline=flow.y+am.ascent;
          const double ann_x=flow.x+(ruby_align==1?0.0:ruby_align==2?c_env-ca_adv:(c_env-ca_adv)*0.5);
          std::string ann_text;
          for(std::size_t i=a0;i<a1;++i)ann_text+=ann_clusters[i].text;
          Fragment f{{ann_x,flow.y,ca_adv,am.ascent+am.descent},
                     ann_clusters[a0].src_begin,ann_clusters[a1-1].src_end,Writing::horizontal,true,{}};
          f.block=flow.block;
          if(out.fragments.size()>first_base)f.base_fragment=ruby_base_at(out,first_base,flow.x+c_env*0.5);
          f.text=std::move(ann_text);f.font_size=ann_size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.font_family=flow.font_family;
          double gx=ann_x;
          for(std::size_t i=a0;i<a1;++i){
            for(const auto& g:ann_clusters[i].glyphs){
              f.glyphs.push_back({g.id,gx+g.x_offset,ann_baseline-g.y_offset,g.missing});
              gx+=g.x_advance;
            }
          }
          out.fragments.push_back(std::move(f));
        }
        if(out.fragments.size()>first_base){flow.last_ruby_begin=first_base;flow.last_ruby_end=out.fragments.size();}
        flow.x+=c_env;flow.last_line=line;
        flow.cur_line_height=std::max(flow.cur_line_height,line);
        // Plain ascent only: consumers add flow.extra themselves.
        flow.cur_line_ascent=std::max(flow.cur_line_ascent,double(base_metrics.ascent));
        flow.cur_column_width=std::max(flow.cur_column_width,line);
      }else{
        const double col_w=std::max(line,flow.cur_column_width);
        if(flow.y>flow.line_start_y+0.01&&flow.y+c_env>v_limit+0.01){
          // Pull a trailing line-end-prohibited opener (e.g. 「) onto the new column with this ruby.
          bool pull_opener=false;
          std::size_t opener_idx=0;
          if(ts.line_break!=3&&!out.fragments.empty()){
            const auto& prev=out.fragments.back();
            if(!prev.ruby&&prev.block==flow.block&&prev.writing==Writing::vertical&&
               prev.bounds.y>flow.line_start_y+0.5&&
               line_end_prohibited(last_codepoint(prev.text))&&
               prev.bounds.height+c_env<=avail+0.01){
              pull_opener=true;
              opener_idx=out.fragments.size()-1;
            }
          }
          flow.y=flow.line_start_y;
          flow.x+=rl?-line:col_w;
          flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_column_width=0;
          if(flow.x+line>w&&flow.x>=0&&line<=w)flow.x=w-line;
          if(pull_opener&&flow.x>=0&&flow.x+line<=w){
            auto& pf=out.fragments[opener_idx];
            const double dx=(flow.x+(line-pf.font_size)*0.5)-pf.bounds.x;
            const double dy=flow.line_start_y-pf.bounds.y;
            pf.bounds.x+=dx;pf.bounds.y+=dy;
            for(auto& g:pf.glyphs){g.pen_x+=dx;g.baseline_y+=dy;}
            flow.y=flow.line_start_y+pf.bounds.height;
          }
        }
        if(flow.x+line>w&&flow.x>=0&&line<=w)flow.x=w-line;
        if(flow.x<0||flow.x+line>w){flow.clipped=true;return false;}
        const double eff_col=std::max(line,flow.cur_column_width);
        const double base_x=flow.x+(eff_col-size)*0.5;
        const double first_y=flow.y+(ruby_align==1?0.0:ruby_align==2?c_env-cb_adv:(c_env-cb_adv)*0.5);
        const std::size_t first_base=out.fragments.size();
        double pen_y=first_y;
        for(std::size_t i=b0;i<b1;++i){
          const auto& c=base_clusters[i];
          if(!c.space){
            Fragment f{{base_x,pen_y,size,c.advance},c.src_begin,c.src_end,Writing::vertical,false,{}};
            f.block=flow.block;f.text=c.text;f.font_size=size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
            double gy=pen_y;
            for(const auto& g:c.glyphs){
              f.glyphs.push_back({g.id,base_x+size*0.5+g.x_offset,gy-g.y_offset,g.missing});
              gy+=std::abs(g.y_advance);
            }
            out.fragments.push_back(std::move(f));
          }
          pen_y+=c.advance;
        }
        if(has_ann){
          const double ann_x=base_x+size;
          const double ann_y=flow.y+(ruby_align==1?0.0:ruby_align==2?c_env-ca_adv:(c_env-ca_adv)*0.5);
          std::string ann_text;
          for(std::size_t i=a0;i<a1;++i)ann_text+=ann_clusters[i].text;
          Fragment f{{ann_x,ann_y,ann_size,ca_adv},
                     ann_clusters[a0].src_begin,ann_clusters[a1-1].src_end,Writing::vertical,true,{}};
          f.block=flow.block;
          if(out.fragments.size()>first_base)f.base_fragment=ruby_base_at(out,first_base,flow.y+c_env*0.5);
          f.text=std::move(ann_text);f.font_size=ann_size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.font_family=flow.font_family;
          double gy=ann_y;
          for(std::size_t i=a0;i<a1;++i){
            for(const auto& g:ann_clusters[i].glyphs){
              f.glyphs.push_back({g.id,ann_x+ann_size*0.5+g.x_offset,gy-g.y_offset,g.missing});
              gy+=std::abs(g.y_advance);
            }
          }
          out.fragments.push_back(std::move(f));
        }
        if(out.fragments.size()>first_base){flow.last_ruby_begin=first_base;flow.last_ruby_end=out.fragments.size();}
        flow.y+=c_env;flow.last_line=eff_col;
        flow.cur_line_height=std::max(flow.cur_line_height,eff_col);
        flow.cur_line_ascent=std::max(flow.cur_line_ascent,double(base_metrics.ascent));
        flow.cur_column_width=std::max(flow.cur_column_width,eff_col);
      }
      return true;
    };

    if(envelope<=avail+0.01||base_clusters.size()<=1){
      if(!emit_chunk(0,base_clusters.size(),0,ann_clusters.size(),true,true))break;
    }else{
      // Long sentence-level <ruby> (wider/taller than one line/column): break
      // across lines/columns and slice the annotation proportionally so it
      // never overflows the viewport edge.
      std::size_t bi=0,ai=0;
      double cum_base=0,cum_ann=0;
      bool ok=true;
      while(bi<base_clusters.size()&&ok){
        double rem=horizontal?(h_limit-flow.x):(v_limit-flow.y);
        const bool mid=horizontal?(flow.x>flow.line_start_x+0.01):(flow.y>flow.line_start_y+0.01);
        if(mid&&rem<base_clusters[bi].advance){
          if(horizontal){
            flow.x=flow.line_start_x;flow.y+=std::max(flow.cur_line_height,line);
          }else{
            const double col_w=std::max(line,flow.cur_column_width);
            flow.y=flow.line_start_y;flow.x+=rl?-line:col_w;
          }
          flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_column_width=0;
          rem=avail;
        }
        std::size_t bj=bi,brk=std::string::npos;
        double sum_b=0;
        while(bj<base_clusters.size()){
          if(bj>bi&&sum_b+base_clusters[bj].advance>rem+0.01)break;
          sum_b+=base_clusters[bj].advance;
          if(line_break_allowed(base_clusters,bj,ts.line_break,ts.word_break))brk=bj+1;
          ++bj;
        }
        if(bj<base_clusters.size()&&brk!=std::string::npos&&brk>bi)bj=brk;
        if(bj==bi)++bj;
        for(std::size_t i=bi;i<bj;++i)cum_base+=base_clusters[i].advance;
        std::size_t aj=ai;
        if(annotated&&!ann_clusters.empty()){
          if(bj>=base_clusters.size()){
            aj=ann_clusters.size();
          }else{
            const double target_ann=ann_advance*(cum_base/std::max(1.0,base_advance));
            double chunk_ann=0;
            while(aj<ann_clusters.size()&&cum_ann<target_ann&&chunk_ann+ann_clusters[aj].advance<=rem+0.01){
              cum_ann+=ann_clusters[aj].advance;
              chunk_ann+=ann_clusters[aj].advance;
              ++aj;
            }
          }
        }
        ok=emit_chunk(bi,bj,ai,aj,bi==0,bj>=base_clusters.size());
        bi=bj;ai=aj;
      }
      if(!ok)break;
    }
  }
  if(out.fragments.size()>frags_before)flow.line_has_content=true;
}

bool view_box(const Node& n,int& width,int& height){
  const std::string text=n.attr("viewbox");
  if(text.empty())return false;
  double x=0,y=0,w=0,h=0;
  std::istringstream in(text);
  if(!(in>>x>>y>>w>>h)||w<=0||h<=0)return false;
  width=std::max(1,int(w));
  height=std::max(1,int(h));
  return true;
}
const Node* svg_image_child(const Node& svg){
  for(const auto& c:svg.children)if(c->kind==Node::Kind::element&&c->tag=="image")return c.get();
  return nullptr;
}

void shaped_visit(const Node& n,LayoutResult& out,double w,double h,Flow& flow,
                  WritingMode mode,double size,std::uint32_t color,bool bold,bool italic,
                  std::string link,const FontLookup& lookup,
                  const ResourceResolver& resolve_resource,const ImageSizeLookup& image_size) {
  bool wants_box=false,box_horizontal=false,is_block=false;
  bool has_block_bg=false;
  std::size_t bg_box_idx=std::size_t(-1),grad_box_idx=std::size_t(-1);
  std::size_t span_frag_begin=out.fragments.size(),bg_img_begin=out.images.size();
  double box_top_y=0,box_left_x=0,box_right_x=0;
  double saved_inline_limit=0;
  struct ContainerInlineGuard {
    Flow& flow; double saved_in; double saved_end; bool active{};
    ~ContainerInlineGuard(){ if(active){ flow.container_inline=saved_in; flow.container_inline_end=saved_end; } }
  };
  struct FontFamilyGuard {
    Flow& flow; std::string saved; bool active{};
    ~FontFamilyGuard(){ if(active) flow.font_family=std::move(saved); }
  };
  ContainerInlineGuard container_guard{flow,flow.container_inline,flow.container_inline_end};
  FontFamilyGuard family_guard{flow,{},false};
  double content_x=0,content_y=0,content_line=0;
  bool vertical_inline=false;
  double span_start_y=0,span_column=0;
  ComputedStyle box_style{};
  if(n.kind==Node::Kind::element){
    if(hidden_tag(n.tag))return;
    if(n.tag=="ruby"){shaped_ruby(n,out,w,h,flow,mode,size,color,bold,italic,link,lookup);return;}
    const auto st=style_of(n);
    if(!st.display)return;
    if(!st.font_family.empty()&&st.font_family!=flow.font_family){
      family_guard.saved=flow.font_family;
      family_guard.active=true;
      flow.font_family=st.font_family;
    }
    mode=st.writing;size=std::max(1.0,st.font_size*flow.font_scale);
    color=(flow.has_text_color&&!st.color_set)?flow.text_color:st.color;
    bold=st.font_weight>=600;italic=st.italic;
    if(n.tag=="a"){
      const auto href=n.attr("href");
      if(!href.empty())link=href;
    }
    const bool horizontal=mode==WritingMode::horizontal_tb;
    wants_box=(n.tag=="div"||n.tag=="span")&&
      (st.border_left>0||st.border_right>0||st.border_top>0||st.border_bottom>0);
    box_horizontal=horizontal;
    box_style=st;
    content_x=flow.x;content_y=flow.y;
    is_block=block_start(n,st);
    const double sc=flow.font_scale;
    if(is_block&&horizontal&&st.clear_mode!=0){
      flow.clear_floats(st.clear_mode);
    }
    // CSS floats (float:left / float:right) in horizontal flow lay out out of
    // flow alongside normal blocks, shrinking line boxes until flow.y clears them.
    if(is_block&&horizontal&&st.float_mode!=0){
      if(flow.line_has_content){
        const double gap=flow.last_line>0?flow.last_line:size*1.2;
        flow.y+=gap;
        flow.line_has_content=false;
      }
      const double avail_l=flow.container_inline;
      const double avail_r=flow.inline_limit>0?flow.inline_limit:(flow.container_inline_end>0?flow.container_inline_end:w);
      const double avail_w=std::max(1.0,avail_r-avail_l);
      const double ft=flow.y+st.margin_top*sc;
      const double m_l=st.margin_left_percent?avail_w*st.margin_left/100.0:st.margin_left*sc;
      const double m_r=st.margin_right_percent?avail_w*st.margin_right/100.0:st.margin_right*sc;
      const double p_l=st.padding_left*sc,p_r=st.padding_right*sc,p_t=st.padding_top*sc,p_b=st.padding_bottom*sc;
      const double b_l=st.border_left*sc,b_r=st.border_right*sc,b_t=st.border_top*sc,b_b=st.border_bottom*sc;
      double cw=avail_w*0.4;
      if(st.width>=0)cw=st.width_percent?avail_w*st.width/100.0:st.width*sc;
      if(st.max_width>=0){
        const double mw=st.max_width_percent?avail_w*st.max_width/100.0:st.max_width*sc;
        cw=std::min(cw,mw);
      }
      const double fw=std::min(avail_w,cw+b_l+p_l+b_r+p_r);
      // CSS 2.1 §9.5.1 Rule 7: if a new float cannot fit horizontally alongside
      // active floats at `ft`, shift it downward past the earliest clearing float.
      double ft_eff=ft;
      for(int guard=0;guard<32;++guard){
        const double fl_l=flow.float_left_at(ft_eff,size,avail_l);
        const double fl_r=flow.float_right_at(ft_eff,size,avail_r);
        if(fl_l==avail_l&&fl_r==avail_r)break;
        if(fl_l+m_l+fw+m_r<=fl_r+0.01)break;
        const double next_b=flow.next_float_bottom(ft_eff,size);
        if(next_b<=ft_eff+0.01)break;
        ft_eff=next_b;
      }
      const double fx=st.float_mode==1
        ?std::max(avail_l,flow.float_left_at(ft_eff,size,avail_l)+m_l)
        :std::max(avail_l,flow.float_right_at(ft_eff,size,avail_r)-m_r-fw);

      const double sv_x=flow.x,sv_y=flow.y,sv_last=flow.last_line,sv_extra=flow.extra,sv_lm=flow.line_mult;
      const double sv_lsx=flow.line_start_x,sv_lim=flow.inline_limit,sv_ci=flow.container_inline,sv_cie=flow.container_inline_end;
      const double sv_clh=flow.cur_line_height,sv_cla=flow.cur_line_ascent,sv_clhl=flow.cur_line_half_lead;
      const double sv_pbm=flow.prev_block_end_margin,sv_pi=flow.pending_indent;
      const bool sv_ps=flow.paragraph_seen,sv_lhc=flow.line_has_content,sv_inf=flow.in_float,sv_rtl=flow.rtl_line;

      ++flow.block;
      const double inner_l=fx+b_l+p_l;
      const double inner_r=std::max(inner_l+1.0,fx+fw-b_r-p_r);
      out.blocks.push_back({flow.block,0,0,1,st.orphans,st.widows,st.text_align,-1,inner_l,st.direction});
      out.blocks.back().limit=inner_r;
      flow.rtl_line=st.direction==1;
      flow.line_mult=st.line_height;
      flow.extra=0;
      flow.y=ft_eff+b_t+p_t;
      flow.line_start_x=inner_l;
      flow.inline_limit=inner_r;
      flow.container_inline=inner_l;
      flow.container_inline_end=inner_r;
      flow.pending_indent=st.text_indent*sc;
      flow.x=flow.rtl_line?inner_r:inner_l+flow.pending_indent;
      flow.paragraph_seen=true;
      flow.line_has_content=false;
      flow.last_line=0;
      flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_line_half_lead=0;
      flow.prev_block_end_margin=0;
      flow.in_float=true;

      const std::size_t fl_frag_begin=out.fragments.size(),fl_img_begin=out.images.size();
      std::size_t fl_bg_idx=std::size_t(-1);
      if((st.background_color&0xffu)!=0){
        fl_bg_idx=out.boxes.size();
        out.boxes.push_back({{fx,ft_eff,fw,0},flow.block,st.background_color,st.border_radius*sc,0,0});
      }
      for(const auto& c:n.children)shaped_visit(*c,out,w,h,flow,mode,size,color,bold,italic,link,lookup,resolve_resource,image_size);
      double content_bot=flow.y+(flow.line_has_content?(flow.last_line>0?flow.last_line:size*1.2):0.0);
      for(std::size_t fi=fl_frag_begin;fi<out.fragments.size();++fi)
        content_bot=std::max(content_bot,out.fragments[fi].bounds.y+out.fragments[fi].bounds.height);
      for(std::size_t ii=fl_img_begin;ii<out.images.size();++ii)
        content_bot=std::max(content_bot,out.images[ii].bounds.y+out.images[ii].bounds.height);
      const double box_h=std::max(0.0,(content_bot+p_b+b_b)-ft_eff);
      if(fl_bg_idx!=std::size_t(-1)){
        out.boxes[fl_bg_idx].rect.height=box_h;
        if(out.fragments.size()>fl_frag_begin)out.boxes[fl_bg_idx].block=out.fragments[fl_frag_begin].block;
      }
      const double fl_bottom=ft_eff+box_h+st.margin_bottom*sc;
      flow.floats.push_back({st.float_mode==2,fx-m_l,fx+fw+m_r,ft_eff,fl_bottom});

      flow.x=sv_x;flow.y=fw>=avail_w*0.72?std::max(sv_y,fl_bottom):sv_y;flow.last_line=sv_last;flow.extra=sv_extra;flow.line_mult=sv_lm;
      flow.line_start_x=sv_lsx;flow.inline_limit=sv_lim;flow.container_inline=sv_ci;flow.container_inline_end=sv_cie;
      flow.cur_line_height=sv_clh;flow.cur_line_ascent=sv_cla;flow.cur_line_half_lead=sv_clhl;
      flow.prev_block_end_margin=sv_pbm;flow.pending_indent=sv_pi;
      flow.paragraph_seen=sv_ps;flow.line_has_content=sv_lhc;flow.in_float=sv_inf;flow.rtl_line=sv_rtl;
      return;
    }
    if(is_block){
      ++flow.block;
      // Chimahon injects break-inside:avoid for figures/tables/images so
      // they are not torn across pages; mirror that for figure/table blocks.
      const int eff_break_inside=(st.break_inside==1||n.tag=="figure"||n.tag=="table")?1:st.break_inside;
      out.blocks.push_back({flow.block,st.break_before,st.break_after,eff_break_inside,st.orphans,st.widows,st.text_align});
      flow.rtl_line=horizontal&&st.direction==1;
      flow.line_mult=st.line_height;
      const double line=(flow.line_mult>0?flow.line_mult*size:std::max<double>(face_for(flow,lookup,size,bold,italic).metrics().line_height,size*1.2));
      content_line=line;
      if(flow.ruby_nodes?flow.ruby_nodes->count(&n)>0:contains_ruby(n)){
        if(horizontal){const auto am=face_for(flow,lookup,size*0.5,bold,italic).metrics();flow.extra=am.ascent+am.descent+size*0.08;}
        else flow.extra=vertical_ruby_extra(size,line);
      }else flow.extra=0;
      const double avail_l=flow.container_inline;
      const double avail_r=flow.inline_limit>0?flow.inline_limit:(flow.container_inline_end>0?flow.container_inline_end:w);
      const double avail_w=std::max(0.0,avail_r-avail_l);
      // Physical per-side box offsets. In horizontal flow the block axis is
      // top->bottom and the inline axis left->right; in vertical-rl they are
      // right->left (block) and top->bottom (inline), and mirrored for lr.
      const bool rl=mode==WritingMode::vertical_rl;
      const double m_block=(horizontal?st.margin_top:(rl?st.margin_right:st.margin_left))*sc;
      const double p_block=(horizontal?st.padding_top:(rl?st.padding_right:st.padding_left))*sc;
      const double b_block=(horizontal?st.border_top:(rl?st.border_right:st.border_left))*sc;
      const double m_inline=horizontal?(st.margin_left_percent?avail_w*st.margin_left/100.0:st.margin_left*sc):st.margin_top*sc;
      const double m_inline_end=horizontal?(st.margin_right_percent?avail_w*st.margin_right/100.0:st.margin_right*sc):st.margin_bottom*sc;
      const double p_inline=(horizontal?st.padding_left:st.padding_top)*sc;
      const double p_inline_end=(horizontal?st.padding_right:st.padding_bottom)*sc;
      const double b_inline=(horizontal?st.border_left:st.border_top)*sc;
      const double b_inline_end=(horizontal?st.border_right:st.border_bottom)*sc;
      if(flow.paragraph_seen){
        const double gap=flow.last_line>0?flow.last_line:line+flow.extra;
        // Adjacent block margins collapse to the larger one, as in CSS.
        const double spacing=std::max(flow.prev_block_end_margin,m_block)+p_block+b_block;
        if(horizontal){
          // flow.y sits on the last laid-out line; advance past it only when
          // it has content. After a <br> (or an empty block) we are already
          // at a fresh line top, and advancing again double-counts spacers.
          flow.y+=(flow.line_has_content?gap:0)+spacing;
        }else{
          // Column boxes stack adjacent: in vertical-rl flow.x is already the
          // left edge of the previous column (including any wide inline image),
          // so stepping left by THIS column's width places it flush; in
          // vertical-lr we must clear the previous column's actual width.
          const double advance_w=rl?(line+flow.extra):std::max(flow.cur_column_width,line+flow.extra);
          const double advance=(flow.line_has_content?advance_w:0)+spacing;
          flow.x+=rl?-advance:advance;
          // When entering a wider child block inside an empty container
          // (e.g. <div class="main"><h3 class="font-120per">), flow.x was
          // positioned for the parent's narrower column; shift left so the
          // child's wider column fits inside [0, w] instead of clipping.
          if(rl&&!flow.line_has_content&&flow.x+line+flow.extra>w){
            flow.x=w-line-flow.extra;
          }
        }
        flow.line_has_content=false;
        flow.prev_block_end_margin=0;
      }else if(horizontal){
        flow.y+=m_block+p_block+b_block;
      }else if(rl){
        flow.x=w-line-flow.extra-m_block-p_block-b_block;
      }else{
        flow.x=m_block+p_block+b_block;
      }
      if(horizontal){
        box_left_x=std::max(0.0,flow.container_inline+m_inline);
        flow.line_start_x=std::min(w-1.0,box_left_x+p_inline+b_inline);
        flow.pending_indent=st.text_indent*sc;
        // RTL: flow.x is the right pen; park it at the left edge until the
        // inline limit is known, then move it to the right edge below.
        flow.x=flow.rtl_line?flow.line_start_x:std::max(0.0,st.text_indent*sc+flow.line_start_x);
      }
      else{flow.line_start_y=flow.container_inline+m_inline+p_inline+b_inline;flow.y=st.text_indent*sc+flow.line_start_y;}
      // A declared width (horizontal) or height (vertical) caps the inline
      // length of this block's lines/columns; max-width/max-height cap it too.
      saved_inline_limit=flow.inline_limit;
      if(horizontal){
        const double outer_right=std::min(w,avail_r);
        box_right_x=std::min(w,std::max(flow.line_start_x,outer_right-m_inline_end));
        const double max_content_end=std::max(flow.line_start_x+1.0,box_right_x-p_inline_end-b_inline_end);
        double declared=-1;
        if(st.width>=0)declared=st.width_percent?avail_w*st.width/100.0:st.width*sc;
        if(st.max_width>=0){
          const double cap=st.max_width_percent?avail_w*st.max_width/100.0:st.max_width*sc;
          const double eff=declared<0?std::max(1.0,max_content_end-flow.line_start_x):declared;
          declared=std::min(eff,cap);
        }
        if(declared>=0){
          box_right_x=std::min(box_right_x,flow.line_start_x+declared+p_inline_end+b_inline_end);
          flow.inline_limit=std::min(max_content_end,flow.line_start_x+declared);
        }else if(m_inline_end!=0||p_inline_end>0||b_inline_end>0||flow.inline_limit>0||flow.container_inline_end>0){
          flow.inline_limit=max_content_end;
        }
      }else{
        const double base=flow.page_h>0?flow.page_h:h;
        const double max_v_end=flow.inline_limit>0?flow.inline_limit:base;
        double declared=-1;
        if(st.height>=0)declared=st.height_percent?base*st.height/100.0:st.height*sc;
        if(st.max_height>=0){
          const double cap=st.max_height_percent?base*st.max_height/100.0:st.max_height*sc;
          const double eff=declared<0?std::max(1.0,max_v_end-flow.line_start_y):declared;
          declared=std::min(eff,cap);
        }
        if(declared>=0)flow.inline_limit=std::min(max_v_end,flow.line_start_y+declared);
      }
      if(!out.blocks.empty()){
        out.blocks.back().limit=flow.inline_limit>0?flow.inline_limit:-1;
        out.blocks.back().origin=horizontal?flow.line_start_x:flow.line_start_y;
        out.blocks.back().direction=st.direction;
      }
      // Carry this block's inline box offsets to descendant blocks when it has
      // element children (a container); restored by the guard on every exit path.
      {
        bool has_element_child=false;
        for(const auto& c:n.children)if(c->kind==Node::Kind::element){has_element_child=true;break;}
        if(has_element_child){
          flow.container_inline=horizontal?flow.line_start_x:flow.line_start_y;
          if(horizontal&&flow.inline_limit>0)flow.container_inline_end=flow.inline_limit;
          container_guard.active=true;
          if(p_block>0||b_block>0)flow.prev_block_end_margin=0;
        }
      }
      if(horizontal&&flow.rtl_line)flow.x=flow.inline_limit>0?flow.inline_limit:w;
      flow.paragraph_seen=true;
      flow.last_space=0;
      flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_line_half_lead=0;flow.cur_column_width=0;
      content_x=flow.x;content_y=flow.y;
      if(horizontal&&n.tag=="hr"){
        const double hr_r=flow.inline_limit>0?flow.inline_limit:w;
        if(hr_r>flow.line_start_x){
          const double hr_y=flow.y+size*0.45;
          out.boxes.push_back({{flow.line_start_x,hr_y,hr_r-flow.line_start_x,1.0},flow.block,0x999999ffu,0,0,0});
          flow.y=hr_y+1.0+size*0.45;
          flow.line_has_content=false;flow.last_line=0;
        }
      }
      if(horizontal&&(wants_box||(st.background_color&0xffu)!=0||(st.background_gradient_color&0xffu)!=0)){
        box_top_y=flow.y-p_block-b_block;
      }
      if(horizontal&&((st.background_color&0xffu)!=0||(st.background_gradient_color&0xffu)!=0)){
        has_block_bg=true;
        const double bw=std::max(0.0,box_right_x-box_left_x);
        if((st.background_color&0xffu)!=0){
          bg_box_idx=out.boxes.size();
          out.boxes.push_back({{box_left_x,box_top_y,bw,0},flow.block,st.background_color,st.border_radius*sc,0,0});
        }
        if((st.background_gradient_color&0xffu)!=0&&st.background_gradient_stop>0){
          grad_box_idx=out.boxes.size();
          out.boxes.push_back({{box_left_x,box_top_y,bw,0},flow.block,st.background_gradient_color,st.border_radius*sc,0,0});
        }
      }
    }
    {
      const auto anchor_id=n.attr("id");
      const auto anchor_name=n.tag=="a"?n.attr("name"):std::string{};
      const auto id=!anchor_id.empty()?anchor_id:anchor_name;
      if(!id.empty())out.anchors.push_back({id,{flow.x,flow.y}});
    }
    vertical_inline=!horizontal&&!is_block&&n.tag!="br"&&n.tag!="img";
    if(vertical_inline){
      const auto m=face_for(flow,lookup,size,bold,italic).metrics();
      content_x=flow.x;content_y=flow.y;
      content_line=std::max<double>(m.line_height,size*1.15);
      span_start_y=flow.y;span_column=content_line;
      box_horizontal=false;
    }
    if(n.tag=="br"){
      const double br_line=flow.line_mult>0?flow.line_mult*size:size*1.2;
      if(horizontal){
        flow.x=flow.rtl_line?(flow.inline_limit>0?flow.inline_limit:w):flow.line_start_x;
        flow.pending_indent=0;
        flow.y+=std::max(flow.cur_line_height,br_line);
      }
      else{flow.y=flow.line_start_y;flow.x+=mode==WritingMode::vertical_rl?-std::max(flow.cur_column_width,br_line):std::max(flow.cur_column_width,br_line);}
      flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_column_width=0;
      flow.line_has_content=false;
      return;
    }
    if(n.tag=="img"||n.tag=="svg"){
      if(!resolve_resource||!image_size){out.diagnostics.push_back("image support is not configured for this render");return;}
      std::string href;
      int iw=0,ih=0;
      bool stretch=false;
      if(n.tag=="svg"){
        const Node* image=svg_image_child(n);
        if(!image){out.diagnostics.push_back("unsupported SVG: no image element");return;}
        href=image->attr("xlink:href");
        if(href.empty())href=image->attr("href");
        view_box(n,iw,ih);
        stretch=lowercase(n.attr("preserveaspectratio"))=="none";
      }else{
        href=n.attr("src");
      }
      if(href.empty()){out.diagnostics.push_back("image has no source");return;}
      // External sources (http/https/data) are rejected by resolve_href.
      // Extension chapters reach the engine with mirrored local files
      // normally; when mirroring failed the remote src survives, and one
      // such image must skip itself, not fail the whole chapter layout.
      std::string resource;
      try{resource=resolve_resource(href);}
      catch(const std::exception&){out.diagnostics.push_back("unsupported image source skipped: "+href);return;}
      try{
        if(iw<=0||ih<=0){
          if(!image_size||!image_size(resource,iw,ih)||iw<=0||ih<=0){out.diagnostics.push_back("cannot determine image size: "+href);return;}
        }
      }catch(const std::exception&){out.diagnostics.push_back("cannot determine image size: "+href);return;}
      double css_w=st.width,css_h=st.height;
      bool css_w_percent=st.width_percent,css_h_percent=st.height_percent;
      if(css_w<0){double value=0;bool percent=false;if(parse_length(n.attr("width"),size,value,percent)){css_w=value;css_w_percent=percent;}}
      if(css_h<0){double value=0;bool percent=false;if(parse_length(n.attr("height"),size,value,percent)){css_h=value;css_h_percent=percent;}}
      const double avail_w=(flow.inline_limit>0?flow.inline_limit:w)-flow.line_start_x;
      const double base_w=(flow.in_float&&avail_w>0)?avail_w:(flow.page_w>0?flow.page_w:w);
      const double base_h=flow.page_h>0?flow.page_h:h;
      auto resolve=[&](double value,bool percent,double base){return value<0?-1.0:(percent?base*value/100.0:value*flow.font_scale);};
      double target_w=resolve(css_w,css_w_percent,base_w);
      double target_h=resolve(css_h,css_h_percent,base_h);
      const bool inline_image=n.tag=="img"&&n.parent&&(n.parent->tag=="p"||inline_tag(n.parent->tag));
      if(flow.in_float&&css_w>=0&&css_w_percent&&css_h>=0&&css_h_percent){
        // Floated image wrapper uses width:100%; height:100% on <img> inside an
        // auto-height float container: fit width cleanly and preserve aspect.
        target_h=target_w*double(ih)/double(iw);
      }else if(target_w<0&&target_h<0){target_w=iw*flow.css_px_scale;target_h=ih*flow.css_px_scale;}
      else if(target_w<0){target_w=target_h*double(iw)/double(ih);}
      else if(target_h<0){target_h=target_w*double(ih)/double(iw);}
      if(target_w<=0||target_h<=0){out.diagnostics.push_back("image has invalid size");return;}
      // A percentage box (typically 100% x 100%) is a page-sized frame, not a
      // request to stretch the artwork. Fit the image inside it instead.
      const bool percentage_box=!flow.in_float&&css_w>=0&&css_h>=0&&css_w_percent&&css_h_percent;
      if((n.tag=="svg"&&!stretch&&css_w>=0&&css_h>=0)||percentage_box){
        const double scale=std::min(target_w/double(iw),target_h/double(ih));
        target_w=double(iw)*scale;
        target_h=double(ih)*scale;
      }
      const double max_w=resolve(st.max_width,st.max_width_percent,base_w);
      const double max_h=resolve(st.max_height,st.max_height_percent,base_h);
      if(max_w>0&&target_w>max_w){target_h*=max_w/target_w;target_w=max_w;}
      if(max_h>0&&target_h>max_h){target_w*=max_h/target_h;target_h=max_h;}
      const bool rl=mode==WritingMode::vertical_rl;
      // Atomic inline in vertical text (CSS Writing Modes 4 §4.2): centered on
      // the central baseline; an image wider than the column widens it away
      // from the previous column (rl: leftward), never over earlier text.
      auto place_in_column=[&](double text_colw,double limit_y,bool is_inline){
        const double column_w=std::max(target_w,text_colw);
        double col_right=flow.x+text_colw;
        if(flow.y>flow.line_start_y&&flow.y+target_h>limit_y+1e-6){
          flow.y=flow.line_start_y;
          flow.x+=rl?-column_w:text_colw;
          col_right=flow.x+column_w;
          flow.cur_column_width=0;flow.cur_line_height=0;
        }
        const double ix=rl?col_right-(column_w+target_w)*0.5:flow.x+(column_w-target_w)*0.5;
        if(rl&&ix<flow.x)flow.x=ix;
        out.images.push_back({{ix,flow.y,target_w,target_h},resource,link,flow.block,is_inline});
        flow.y+=target_h;
        flow.cur_column_width=std::max(flow.cur_column_width,column_w);
        flow.cur_line_height=std::max(flow.cur_line_height,column_w);
        flow.last_line=std::max(flow.last_line,column_w);
        flow.line_has_content=true;
      };
      // A large inline-block illustration (.fit) cannot share a line/column with
      // surrounding text; lay it out as a block box (CSS 2.1 §9.2.1).
      // Vertical checks width against page width; horizontal checks both height
      // (tall portrait artwork on wide desktop screens can be < 50% width) and width.
      const bool large_vertical_fit=!horizontal&&base_w>0&&target_w>=base_w*0.5;
      const bool large_horizontal_fit=horizontal&&(
        target_h>size*2.5||
        (base_w>0&&target_w>=base_w*0.5)||
        (base_h>0&&target_h>=base_h*0.25));
      if(st.display_mode==4&&!flow.rtl_line&&!large_vertical_fit&&!large_horizontal_fit){
        // Small display:inline-block images (gaiji, inline icons) flow inline:
        // they occupy space in the current line/column and expand its line box.
        if(horizontal){
          const double base_limit=flow.inline_limit>0?flow.inline_limit:w;
          const double max_inline_w=std::max(1.0,base_limit-flow.line_start_x);
          if(target_w>max_inline_w&&target_w>0){
            target_h*=max_inline_w/target_w;target_w=max_inline_w;
          }
          if(base_h>0&&target_h>base_h){
            target_w*=base_h/target_h;target_h=base_h;
          }
          const auto lm=face_for(flow,lookup,size,bold,italic).metrics();
          const double base_line_h=(flow.line_mult>0?flow.line_mult*size:std::max<double>(lm.line_height,size*1.15))+flow.extra;
          double line_h=std::max(flow.cur_line_height,base_line_h);
          const double limit=flow.in_float?base_limit:flow.float_right_at(flow.y,line_h,base_limit);
          if(flow.line_has_content&&flow.x+target_w>limit){
            flow.x=flow.line_start_x;flow.y+=line_h;
            flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_line_half_lead=0;flow.line_has_content=false;
            line_h=base_line_h;
          }
          if(!flow.line_has_content&&!flow.in_float){
            flow.x=std::max(flow.x,flow.float_left_at(flow.y,line_h,flow.line_start_x));
          }
          const double eff_line_h=std::max(line_h,target_h);
          const double eff_ascent=flow.cur_line_ascent>0?flow.cur_line_ascent:lm.ascent;
          const double eff_hl=flow.cur_line_ascent>0?flow.cur_line_half_lead:std::max(0.0,(line_h-flow.extra-std::max<double>(double(lm.ascent+lm.descent),size))*0.5);
          const double baseline=flow.y+flow.extra+eff_hl+eff_ascent;
          double img_y=baseline-target_h;
          if(st.vertical_align==4)img_y=baseline-size*0.35-target_h*0.5;
          else if(st.vertical_align==5||st.vertical_align==6)img_y=baseline+lm.descent-target_h;
          else if(st.vertical_align==3)img_y=flow.y;
          img_y=std::max(flow.y,std::min(img_y,flow.y+eff_line_h-target_h));
          out.images.push_back({{flow.x,img_y,target_w,target_h},resource,link,flow.block,true});
          flow.x+=target_w;
          flow.cur_line_height=std::max(flow.cur_line_height,eff_line_h);
          flow.cur_line_ascent=std::max(flow.cur_line_ascent,double(lm.ascent));
          flow.last_line=std::max(flow.last_line,flow.cur_line_height);
          flow.line_has_content=true;
          return;
        }
        const double limit_y=flow.inline_limit>0?flow.inline_limit:h;
        if(target_h>limit_y&&limit_y>0){target_w*=limit_y/target_h;target_h=limit_y;}
        const double text_colw=flow.cur_column_width>0?flow.cur_column_width
          :std::max(flow.line_mult*size,size*1.2)+flow.extra;
        place_in_column(text_colw,limit_y,true);
        return;
      }
      if(inline_image&&st.display_mode!=2&&
         (target_h<=size*2.5||(!css_w_percent&&css_w>=0&&css_w<base_w*0.5&&target_h<=size*2.5)||(!css_h_percent&&css_h>=0&&target_h<base_h*0.25&&target_h<=size*2.5))){
        if(mode==WritingMode::horizontal_tb){
          const double base_limit=flow.inline_limit>0?flow.inline_limit:w;
          const double max_inline_w=std::max(1.0,base_limit-flow.line_start_x);
          if(target_w>max_inline_w&&target_w>0){target_h*=max_inline_w/target_w;target_w=max_inline_w;}
          if(base_h>0&&target_h>base_h){target_w*=base_h/target_h;target_h=base_h;}
          const auto lm=face_for(flow,lookup,size,bold,italic).metrics();
          const double base_line_h=(flow.line_mult>0?flow.line_mult*size:std::max<double>(lm.line_height,size*1.15))+flow.extra;
          double line_h=std::max(flow.cur_line_height,base_line_h);
          const double limit=flow.in_float?base_limit:flow.float_right_at(flow.y,line_h,base_limit);
          if(flow.line_has_content&&flow.x+target_w>limit){
            flow.x=flow.line_start_x;
            flow.y+=line_h;
            flow.cur_line_height=base_line_h;
            flow.cur_line_ascent=lm.ascent;
            const double content_h=std::max<double>(double(lm.ascent+lm.descent),size);
            flow.cur_line_half_lead=std::max(0.0,(base_line_h-flow.extra-content_h)*0.5);
            flow.line_has_content=false;
            line_h=base_line_h;
          }
          if(!flow.line_has_content&&!flow.in_float){
            flow.x=std::max(flow.x,flow.float_left_at(flow.y,line_h,flow.line_start_x));
          }
          const double eff_line_h=std::max(line_h,target_h);
          const double eff_ascent=flow.cur_line_ascent>0?flow.cur_line_ascent:lm.ascent;
          const double eff_hl=flow.cur_line_ascent>0?flow.cur_line_half_lead:std::max(0.0,(line_h-flow.extra-std::max<double>(double(lm.ascent+lm.descent),size))*0.5);
          const double baseline=flow.y+flow.extra+eff_hl+eff_ascent;
          double img_y=baseline-target_h;
          if(st.vertical_align==4)img_y=baseline-size*0.35-target_h*0.5;
          else if(st.vertical_align==5||st.vertical_align==6)img_y=baseline+lm.descent-target_h;
          else if(st.vertical_align==3)img_y=flow.y;
          img_y=std::max(flow.y,std::min(img_y,flow.y+eff_line_h-target_h));
          out.images.push_back({{flow.x,img_y,target_w,target_h},resource,link,flow.block,true});
          flow.x+=target_w;
          flow.cur_line_height=std::max(flow.cur_line_height,eff_line_h);
          flow.cur_line_ascent=std::max(flow.cur_line_ascent,double(lm.ascent));
          flow.last_line=std::max(flow.last_line,flow.cur_line_height);
        }else{
          if(flow.y>0&&flow.y+target_h>base_h){flow.y=0;flow.x+=mode==WritingMode::vertical_rl?-size:size;}
          const double column=std::max(size*1.5,target_w);
          out.images.push_back({{flow.x+(column-target_w)*0.5,flow.y,target_w,target_h},resource,link,flow.block,true});
          flow.y+=target_h;
        }
        flow.line_has_content=true;
        return;
      }
      if(mode==WritingMode::horizontal_tb){
        if(flow.in_float){
          const double cw=std::max(1.0,avail_w);
          if(target_w>cw){target_h*=cw/target_w;target_w=cw;}
          out.images.push_back({{flow.line_start_x,flow.y,target_w,target_h},resource,link,flow.block,false});
          flow.y+=target_h;flow.x=flow.line_start_x;
          flow.line_has_content=false;
          return;
        }
        if(flow.line_has_content){flow.x=flow.line_start_x;flow.y+=std::max(flow.cur_line_height,flow.last_line>0?flow.last_line:size*1.2);}
        if(base_h>0&&target_h>base_h){target_w*=base_h/target_h;target_h=base_h;}
        if(base_w>0&&target_w>base_w){target_h*=base_w/target_w;target_w=base_w;}
        // Only snap/pre-center against raw page_h when snap_pages is active;
        // fragment_pages() handles pagination + standalone centering cleanly,
        // and continuous mode must not inject blank page-sized voids.
        if(flow.snap_pages&&base_h>0&&flow.y>0){
          const double page_bottom=(std::floor(flow.y/base_h+1e-9)+1.0)*base_h;
          if(flow.y+target_h>page_bottom+1e-6)flow.y=page_bottom;
        }
        double draw_y=flow.y;
        const bool at_page_start=flow.snap_pages&&base_h>0&&
          std::abs(flow.y/base_h-std::round(flow.y/base_h))<1e-6;
        if(at_page_start&&target_h>base_h*0.35&&target_h<base_h*0.92)
          draw_y=flow.y+(base_h-target_h)*0.5;
        out.images.push_back({{(base_w-target_w)*0.5,draw_y,target_w,target_h},resource,link,flow.block,false});
        flow.y=draw_y+target_h;
        flow.x=flow.line_start_x;
        flow.cur_line_height=0;flow.cur_line_ascent=0;flow.cur_line_half_lead=0;
        flow.last_line=0;
      }else{
        if(base_h>0&&target_h>base_h){target_w*=base_h/target_h;target_h=base_h;}
        if(base_w>0&&target_w>base_w){target_h*=base_w/target_w;target_w=base_w;}
        if(target_w<base_w*0.5){
          // A narrow image (chapter-title strip, inline illustration) sits at
          // the top of the current column and text continues below it in the
          // same column. Treating it as a full-page block pushed the rest of
          // the chapter off the left edge of the page.
          place_in_column(std::max(flow.cur_column_width,size*1.5),base_h,false);
          return;
        }
        // Block-level image in vertical flow: a block box stacked after the
        // current column in the block direction (rl: right to left), centered
        // on the inline axis. Pagination (fragment.cpp, break-inside: avoid)
        // moves it to the next page when it does not fit beside the text.
        const double text_colw=(flow.line_mult>0?flow.line_mult*size:size*1.2)+flow.extra;
        const double draw_y=std::max(0.0,(base_h-target_h)*0.5);
        if(rl){
          // Column box: [flow.x, flow.x+width]; an open column ends at flow.x,
          // a fresh block's first column has not been filled yet.
          const double right=flow.line_has_content?flow.x:flow.x+text_colw;
          out.images.push_back({{right-target_w,draw_y,target_w,target_h},resource,link,flow.block});
          // The next block advances by its own column width from here, so its
          // first column ends exactly at the image's left edge.
          flow.x=right-target_w;
          flow.line_has_content=true;
        }else{
          const double left=flow.line_has_content?flow.x+std::max(flow.cur_column_width,text_colw):flow.x;
          out.images.push_back({{left,draw_y,target_w,target_h},resource,link,flow.block});
          flow.x=left+target_w;
          flow.line_has_content=false;
        }
        flow.y=flow.line_start_y;
        flow.cur_column_width=0;flow.cur_line_height=0;
        flow.last_line=0;
        return;
      }
      flow.line_has_content=false;
      return;
    }  }
  if(n.kind==Node::Kind::text){
    if(n.text.empty())return;
    if(n.parent&&(n.parent->tag.empty()||n.parent->tag=="html")&&whitespace(n.text))return;
    auto& face=face_for(flow,lookup,size,bold,italic);
    const auto metrics=face.metrics();
    const auto ts=style_of(n);
    const bool horizontal=mode==WritingMode::horizontal_tb;
    const auto direction=horizontal?(ts.direction?text::Direction::HorizontalRTL:text::Direction::Horizontal):text::Direction::Vertical;
    // pre / pre-wrap / pre-line keep author newlines and leading spaces;
    // everywhere else HTML whitespace collapses.
    const bool preserve=ts.white_space==1||ts.white_space==2||ts.white_space==4;
    const std::size_t frags_before=out.fragments.size();
    auto clusters=build_clusters(n,face,direction,size,ts.letter_spacing*flow.font_scale,ts.word_spacing*flow.font_scale,ts.text_transform,flow.fallback_lookup,bold,italic);
    if(!preserve&&clusters.size()>=3){
      // W3C CSS Text Module Level 3 §4.1.2 (Segment Break Transformation Rules):
      // remove segment breaks (\n/\r) sitting between two non-Hangul East Asian
      // Wide characters so hard-wrapped Chinese/Japanese XHTML never inserts
      // bogus Latin spaces or splits before punctuation.
      auto is_non_hangul_cjk=[](const Cluster& cl){
        if(!cl.wide)return false;
        const std::uint32_t cp=first_codepoint(cl.text);
        return !(cp>=0xac00&&cp<=0xd7a3)&&!(cp>=0x3130&&cp<=0x318f);
      };
      std::vector<Cluster> compacted;
      compacted.reserve(clusters.size());
      for(std::size_t ci=0;ci<clusters.size();){
        if(clusters[ci].space){
          std::size_t cj=ci;
          bool has_seg_break=false;
          while(cj<clusters.size()&&clusters[cj].space){
            if(clusters[cj].text.find('\n')!=std::string::npos||clusters[cj].text.find('\r')!=std::string::npos)
              has_seg_break=true;
            ++cj;
          }
          if(has_seg_break&&!compacted.empty()&&cj<clusters.size()&&
             is_non_hangul_cjk(compacted.back())&&is_non_hangul_cjk(clusters[cj])){
            ci=cj;
            continue;
          }
          for(std::size_t s=ci;s<cj;++s)compacted.push_back(std::move(clusters[s]));
          ci=cj;
          continue;
        }
        compacted.push_back(std::move(clusters[ci]));
        ++ci;
      }
      clusters=std::move(compacted);
    }
    if(horizontal&&((ts.direction==1)!=flow.rtl_line)){
      // Opposite-direction inline run: placement needs visual order within
      // the run (build_clusters already returned logical order for RTL).
      std::reverse(clusters.begin(),clusters.end());
    }
    const double node_line=(flow.line_mult>0?flow.line_mult*size:std::max<double>(metrics.line_height,size*1.15))+flow.extra;
    double line=std::max(node_line,flow.cur_line_height);
    flow.cur_line_height=line;
    const double node_content_h=std::max<double>(double(metrics.ascent+metrics.descent),size);
    const double node_half_lead=std::max(0.0,(node_line-flow.extra-node_content_h)*0.5);
    if(double(metrics.ascent)>=flow.cur_line_ascent){
      flow.cur_line_ascent=double(metrics.ascent);
      flow.cur_line_half_lead=node_half_lead;
    }else if(flow.cur_line_ascent==0){
      flow.cur_line_ascent=double(metrics.ascent);
      flow.cur_line_half_lead=node_half_lead;
    }
    double baseline_shift=0;
    if(horizontal){
      if(ts.vertical_align==1)baseline_shift=-size*0.33;
      else if(ts.vertical_align==2)baseline_shift=size*0.20;
      else if(ts.vertical_align==4)baseline_shift=-size*0.12;
      else if(ts.vertical_align==5)baseline_shift=size*0.12;
    }
    if(horizontal&&flow.rtl_line){
      // RTL paragraph: clusters are in logical order, the pen starts at the
      // right edge and moves left. Alignment (center/justify) is finished by
      // apply_text_alignment; physical-left lines anchor at the left here.
      const double limit=flow.inline_limit>0?flow.inline_limit:w;
      const double left_bound=flow.line_start_x;
      std::size_t k=0;
      while(k<clusters.size()){
        if(flow.y+line>h){flow.clipped=true;break;}
        double right_start=flow.line_has_content?flow.x:limit-flow.pending_indent;
        if(flow.line_has_content&&right_start-clusters[k].advance<left_bound){
          flow.y+=line;
          line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;
          flow.line_has_content=false;flow.pending_indent=0;
          continue;
        }
        snap_line_to_page(flow,mode,line);
        const double baseline=flow.y+flow.extra+flow.cur_line_ascent+baseline_shift;
        const double avail=std::max(0.0,right_start-left_bound);
        std::size_t end=k,brk=std::string::npos;
        double width=0;
        while(end<clusters.size()){
          if(end>k&&width+clusters[end].advance>avail)break;
          width+=clusters[end].advance;
          if(preserve&&clusters[end].text=="\n"){++end;break;}
          if(line_break_allowed(clusters,end,ts.line_break,ts.word_break))brk=end+1;
          ++end;
        }
        if(end<clusters.size()&&brk!=std::string::npos&&brk>k){
          if(!ts.overflow_wrap||word_fits(clusters,brk,avail,ts.word_break))end=brk;
        }
        // UAX #9 L2: reorder embedded LTR runs (Latin/Cyrillic/digits + joining
        // spaces/punctuation) AFTER line wrapping, on this wrapped line [k, end)
        // only, so multi-word LTR phrases wrap in logical order and read L->R.
        std::vector<std::size_t> line_order(end-k);
        for(std::size_t m=0;m<end-k;++m)line_order[m]=k+m;
        {
          auto ltr_run_char=[](const Cluster& c){
            if(c.text.empty())return false;
            const std::uint32_t cp=first_codepoint(c.text);
            return (cp>='A'&&cp<='Z')||(cp>='a'&&cp<='z')||(cp>='0'&&cp<='9')||
                   (cp>=0x0660&&cp<=0x0669)||(cp>=0x06f0&&cp<=0x06f9)||
                   (cp>=0x00c0&&cp<=0x024f)||(cp>=0x0400&&cp<=0x04ff);
          };
          auto ltr_neutral_join=[](const Cluster& c){
            if(c.space)return true;
            if(c.text.size()==1){
              const char ch=c.text[0];
              return ch=='.'||ch==','||ch==':'||ch=='/'||ch=='-'||ch=='+'||ch=='\''||ch=='%';
            }
            return false;
          };
          for(std::size_t a=0;a<line_order.size();){
            if(!ltr_run_char(clusters[line_order[a]])){++a;continue;}
            std::size_t b=a+1;
            while(b<line_order.size()){
              if(ltr_run_char(clusters[line_order[b]])){++b;continue;}
              if(ltr_neutral_join(clusters[line_order[b]])){
                std::size_t look=b+1;
                while(look<line_order.size()&&ltr_neutral_join(clusters[line_order[look]]))++look;
                if(look<line_order.size()&&ltr_run_char(clusters[line_order[look]])){b=look;continue;}
              }
              break;
            }
            std::reverse(line_order.begin()+std::ptrdiff_t(a),line_order.begin()+std::ptrdiff_t(b));
            a=b;
          }
        }
        double seg_width=0;
        for(std::size_t i=k;i<end;++i)seg_width+=clusters[i].advance;
        double seg_right=right_start;
        if(!flow.line_has_content&&ts.text_align==0)
          seg_right=left_bound+flow.pending_indent+seg_width;
        double pen_right=seg_right;
        const bool at_line_start=!flow.line_has_content;
        for(std::size_t oi=0;oi<line_order.size();++oi){
          const std::size_t i=line_order[oi];
          const auto& c=clusters[i];
          if(c.space){
            if(at_line_start&&oi==0&&!preserve)continue;
            flow.last_space+=c.advance;
            pen_right-=c.advance;
            continue;
          }
          if(c.overhang_space)flow.last_space+=c.advance;else flow.last_space=0;
          const double fx=pen_right-c.advance;
          if(fx>=left_bound-0.01){
            Fragment f{{fx,flow.y,c.advance,line},c.src_begin,c.src_end,Writing::horizontal,false,{}};
            f.block=flow.block;f.text=c.text;f.font_size=size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
            double gx=fx;
            for(const auto& g:c.glyphs){
              f.glyphs.push_back({g.id,gx+g.x_offset,baseline-g.y_offset,g.missing,g.fallback_slot});
              gx+=std::abs(g.x_advance);
            }
            out.fragments.push_back(std::move(f));
          }
          pen_right-=c.advance;
        }
        flow.x=pen_right;
        if(end<clusters.size()){
          k=end;
          if(!preserve)while(k<clusters.size()&&clusters[k].space)++k;
          flow.y+=line;
          line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;
          flow.line_has_content=false;flow.pending_indent=0;
        }else k=end;
      }
      flow.last_line=line;
    }else if(horizontal){
      const double base_limit=flow.inline_limit>0?flow.inline_limit:w;
      // W3C JLREQ §3.1.7 (oidashi / push-out) & Unicode UAX #14:
      // Pulls the trailing unbreakable unit on the current horizontal line back
      // to the last legal break opportunity onto the next line, so cross-node
      // kinsoku never leaves a line-start-prohibited char (e.g. `）` before `，`)
      // or splits a non-CJK word (e.g. `cl-02`).
      auto try_pull_prev_to_new_line=[&](double extra_needed,double cur_lx0)->bool{
        if(ts.line_break==3||out.fragments.empty())return false;
        const std::size_t pull_end=out.fragments.size();
        std::size_t pull_begin=pull_end-1;
        if(pull_end==flow.last_ruby_end&&flow.last_ruby_begin<flow.last_ruby_end){
          pull_begin=flow.last_ruby_begin;
        }else if(out.fragments[pull_begin].ruby){
          return false;
        }
        auto base_at=[&](std::size_t idx)->const Fragment*{
          if(!out.fragments[idx].ruby)return &out.fragments[idx];
          for(std::size_t j=idx;j<pull_end;++j){
            if(!out.fragments[j].ruby)return &out.fragments[j];
          }
          return nullptr;
        };
        while(pull_begin>0){
          const Fragment* cur_p=base_at(pull_begin);
          if(!cur_p)return false;
          const auto& prev=out.fragments[pull_begin-1];
          if(prev.block!=flow.block||prev.writing!=Writing::horizontal||
             std::abs(prev.bounds.y-flow.y)>0.5)break;
          const std::uint32_t cur_cp=first_codepoint(cur_p->text);
          const std::uint32_t prev_cp=last_codepoint(prev.text);
          const double gap=cur_p->bounds.x-(prev.bounds.x+prev.bounds.width);
          const bool has_space_gap=gap>std::max(1.5,cur_p->font_size*0.12);
          const bool forbid_break=
            line_start_prohibited(cur_cp)||
            line_end_prohibited(prev_cp)||
            is_non_breaking_glue(prev_cp)||
            is_non_breaking_glue(cur_cp)||
            (!has_space_gap&&!is_cjk_or_hangul_breakable(prev_cp)&&!is_cjk_or_hangul_breakable(cur_cp));
          if(!forbid_break)break;
          if(prev.ruby)return false;
          --pull_begin;
        }
        double min_x=1e18,max_x=-1e18;
        const Fragment* first_base=nullptr;
        for(std::size_t pi=pull_begin;pi<pull_end;++pi){
          const auto& pf=out.fragments[pi];
          if(pf.block!=flow.block||pf.writing!=Writing::horizontal||
             std::abs(pf.bounds.y-flow.y)>0.5)return false;
          min_x=std::min(min_x,pf.bounds.x);
          max_x=std::max(max_x,pf.bounds.x+pf.bounds.width);
          if(!pf.ruby&&!first_base)first_base=&pf;
        }
        if(!first_base||min_x<=cur_lx0+0.5)return false;
        if(line_start_prohibited(first_codepoint(first_base->text)))return false;
        const double pull_w=max_x-min_x;
        const double next_y=flow.y+line;
        if(next_y+node_line>h)return false;
        const double next_lx0=flow.in_float?flow.line_start_x:flow.float_left_at(next_y,node_line,flow.line_start_x);
        const double next_limit=flow.in_float?base_limit:flow.float_right_at(next_y,node_line,base_limit);
        if(pull_w+extra_needed>(next_limit-next_lx0)+0.01)return false;
        const double dx=next_lx0-min_x;
        for(std::size_t pi=pull_begin;pi<pull_end;++pi){
          auto& pf=out.fragments[pi];
          const double dy=next_y-pf.bounds.y;
          pf.bounds.x+=dx;pf.bounds.y+=dy;
          for(auto& g:pf.glyphs){g.pen_x+=dx;g.baseline_y+=dy;}
        }
        flow.y=next_y;
        flow.x=next_lx0+pull_w;
        line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;flow.cur_line_half_lead=node_half_lead;
        flow.line_has_content=true;
        return true;
      };
      std::size_t k=0;
      bool h_pulled_at_k0=false;
      while(k<clusters.size()){
        if(flow.y+line>h){flow.clipped=true;break;}
        const double lx0=flow.in_float?flow.line_start_x:flow.float_left_at(flow.y,line,flow.line_start_x);
        const double limit=flow.in_float?base_limit:flow.float_right_at(flow.y,line,base_limit);
        if(!flow.line_has_content&&flow.x<lx0)flow.x=lx0;
        if(!flow.in_float&&limit-flow.x<clusters[k].advance&&(lx0>flow.line_start_x||limit<base_limit)){
          flow.y=flow.next_float_bottom(flow.y,line);
          flow.x=flow.line_start_x;
          flow.line_has_content=false;
          continue;
        }
        // A run that continues an inline line starts mid-line; wrap before it
        // when the next cluster cannot fit instead of overlapping the margin.
        if(flow.x>lx0+0.01&&flow.x+clusters[k].advance>limit){
          // Cross-node kinsoku pull for horizontal CJK/punctuation boundaries.
          const bool need_pull=k==0&&!h_pulled_at_k0&&ts.line_break!=3&&
            (line_start_prohibited(first_codepoint(clusters[k].text))||
             (!out.fragments.empty()&&!out.fragments.back().ruby&&
              out.fragments.back().block==flow.block&&
              out.fragments.back().writing==Writing::horizontal&&
              std::abs(out.fragments.back().bounds.y-flow.y)<0.5&&
              line_end_prohibited(last_codepoint(out.fragments.back().text))));
          if(need_pull&&try_pull_prev_to_new_line(clusters[k].advance,lx0)){
            h_pulled_at_k0=true;
            continue;
          }
          flow.x=flow.line_start_x;flow.y+=line;
          line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;flow.cur_line_half_lead=node_half_lead;
          flow.line_has_content=false;
          continue;
        }
        snap_line_to_page(flow,mode,line);
        // Align to the tallest ascent on the shared line box plus CSS half-leading.
        const double baseline=flow.y+flow.extra+flow.cur_line_half_lead+flow.cur_line_ascent+baseline_shift;
        std::size_t end=k,brk=std::string::npos;
        double pen=flow.x,x_end=flow.x;
        while(end<clusters.size()){
          if(end>k&&x_end+clusters[end].advance>limit)break;
          x_end+=clusters[end].advance;
          if(preserve&&clusters[end].text=="\n"){++end;break;}
          if(line_break_allowed(clusters,end,ts.line_break,ts.word_break))brk=end+1;
          ++end;
        }
        // Prefer the last break opportunity on the line (spaces or CJK boundaries)
        // so Latin words stay whole and CJK/Korean wraps cleanly.
        if(end<clusters.size()&&brk!=std::string::npos&&brk>k){
          // With overflow-wrap: break-word, fill the line instead of moving a
          // word that could not fit on a fresh line either.
          if(!ts.overflow_wrap||word_fits(clusters,brk,limit,ts.word_break))end=brk;
        }else if(k==0&&!h_pulled_at_k0&&end<clusters.size()&&brk==std::string::npos&&
                 flow.x>lx0+0.01&&ts.line_break!=3&&
                 (line_start_prohibited(first_codepoint(clusters[end].text))||
                  line_end_prohibited(last_codepoint(clusters[end-1].text)))){
          // Started mid-line (after <span>/<a>) with no legal break before a
          // kinsoku-prohibited boundary (e.g. `<span class="character">[。]</span>`
          // or `を，`): wrap this short prefix onto a fresh line instead of
          // stranding `[` at line end or orphaning `。`/`，` at the next line start.
          double run_w=0;
          for(std::size_t i=k;i<=end;++i)run_w+=clusters[i].advance;
          const double next_y=flow.y+line;
          const double next_lx0=flow.in_float?flow.line_start_x:flow.float_left_at(next_y,node_line,flow.line_start_x);
          const double next_limit=flow.in_float?base_limit:flow.float_right_at(next_y,node_line,base_limit);
          if(run_w<=(next_limit-next_lx0)+0.01){
            const bool need_pull=line_start_prohibited(first_codepoint(clusters[k].text))||
              (!out.fragments.empty()&&!out.fragments.back().ruby&&
               out.fragments.back().block==flow.block&&
               out.fragments.back().writing==Writing::horizontal&&
               std::abs(out.fragments.back().bounds.y-flow.y)<0.5&&
               line_end_prohibited(last_codepoint(out.fragments.back().text)));
            if(need_pull&&try_pull_prev_to_new_line(run_w,lx0)){
              h_pulled_at_k0=true;
              continue;
            }
            if(!line_start_prohibited(first_codepoint(clusters[k].text))){
              h_pulled_at_k0=true;
              flow.x=flow.line_start_x;flow.y+=line;
              line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;flow.cur_line_half_lead=node_half_lead;
              flow.line_has_content=false;
              continue;
            }
          }
        }
        bool emitted_ink=flow.line_has_content;
        for(std::size_t i=k;i<end;++i){
          const auto& c=clusters[i];
          if(c.space){
            if(!emitted_ink&&!preserve)continue;
            flow.last_space+=c.advance;
            pen+=c.advance;
            continue;
          }
          emitted_ink=true;
          if(c.overhang_space)flow.last_space+=c.advance;else flow.last_space=0;
          if(pen+c.advance<=limit+0.01){
            Fragment f{{pen,flow.y,c.advance,line},c.src_begin,c.src_end,Writing::horizontal,false,{}};
            f.block=flow.block;f.text=c.text;f.font_size=size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
            double gx=pen;
            for(const auto& g:c.glyphs){
              f.glyphs.push_back({g.id,gx+g.x_offset,baseline-g.y_offset,g.missing,g.fallback_slot});
              gx+=std::abs(g.x_advance);
            }
            out.fragments.push_back(std::move(f));
          }
          pen+=c.advance;
        }
        flow.x=pen;
        if(end<clusters.size()){
          k=end;
          if(!preserve)while(k<clusters.size()&&clusters[k].space)++k;
          flow.x=flow.line_start_x;flow.y+=line;
          line=node_line;flow.cur_line_height=node_line;flow.cur_line_ascent=metrics.ascent;flow.cur_line_half_lead=node_half_lead;
          flow.line_has_content=false;
        }else k=end;
      }
      flow.last_line=line;
    }else{
      double column=std::max(line,flow.cur_column_width);
      flow.cur_column_width=column;
      const double limit=flow.inline_limit>0?flow.inline_limit:h;
      const bool v_rl=mode==WritingMode::vertical_rl;
      // Pulls the trailing character (or ruby group) from the previous column
      // onto the new column to satisfy JLREQ kinsoku across inline boundaries.
      auto try_pull_prev_to_new_column=[&](double extra_needed)->bool{
        if(ts.line_break==3||out.fragments.empty())return false;
        std::size_t pull_begin=out.fragments.size()-1;
        const std::size_t pull_end=out.fragments.size();
        if(pull_end==flow.last_ruby_end&&flow.last_ruby_begin<flow.last_ruby_end){
          pull_begin=flow.last_ruby_begin;
        }else if(out.fragments[pull_begin].ruby){
          return false;
        }
        while(pull_begin>0){
          const auto& cur_f=out.fragments[pull_begin];
          const auto& prev2=out.fragments[pull_begin-1];
          if(prev2.block!=flow.block||prev2.writing!=Writing::vertical||
             std::abs(prev2.bounds.x-cur_f.bounds.x)>=column)break;
          const std::uint32_t cur_cp=first_codepoint(cur_f.text);
          const std::uint32_t prev_cp=last_codepoint(prev2.text);
          const double gap=cur_f.bounds.y-(prev2.bounds.y+prev2.bounds.height);
          const bool has_space_gap=gap>std::max(1.5,cur_f.font_size*0.12);
          const bool forbid_break=
            line_start_prohibited(cur_cp)||
            line_end_prohibited(prev_cp)||
            is_non_breaking_glue(prev_cp)||
            is_non_breaking_glue(cur_cp)||
            (!has_space_gap&&!is_cjk_or_hangul_breakable(prev_cp)&&!is_cjk_or_hangul_breakable(cur_cp));
          if(!forbid_break)break;
          if(prev2.ruby)return false;
          --pull_begin;
        }
        double min_y=1e18,max_y=-1e18;
        std::size_t ref_idx=pull_begin;
        bool has_base=false;
        for(std::size_t pi=pull_begin;pi<pull_end;++pi){
          const auto& pf=out.fragments[pi];
          if(pf.block!=flow.block||pf.writing!=Writing::vertical)return false;
          min_y=std::min(min_y,pf.bounds.y);
          max_y=std::max(max_y,pf.bounds.y+pf.bounds.height);
          if(!pf.ruby&&!has_base){ref_idx=pi;has_base=true;}
        }
        if(!has_base||min_y<=flow.line_start_y+0.5)return false;
        const double pull_h=max_y-min_y;
        if(pull_h+extra_needed>(limit-flow.line_start_y)+0.01)return false;
        const double next_x=flow.x+(v_rl?-node_line:column);
        double clamped_x=next_x;
        if(clamped_x+node_line>w&&clamped_x>=0&&node_line<=w)clamped_x=w-node_line;
        if(clamped_x<0||clamped_x+node_line>w)return false;
        flow.x=clamped_x;
        column=node_line;flow.cur_column_width=node_line;
        const auto& ref_f=out.fragments[ref_idx];
        const double dx=(flow.x+(column-ref_f.font_size)*0.5)-ref_f.bounds.x;
        const double dy=flow.line_start_y-min_y;
        for(std::size_t pi=pull_begin;pi<pull_end;++pi){
          auto& pf=out.fragments[pi];
          pf.bounds.x+=dx;pf.bounds.y+=dy;
          for(auto& g:pf.glyphs){g.pen_x+=dx;g.baseline_y+=dy;}
        }
        flow.y=flow.line_start_y+pull_h;
        flow.line_has_content=true;
        return true;
      };
      std::size_t k=0;
      bool pulled_at_k0=false;
      while(k<clusters.size()){
        if(flow.x+column>w&&flow.x>=0&&column<=w)flow.x=w-column;
        if(flow.x<0||flow.x+column>w){flow.clipped=true;break;}
        // A run that continues a vertical column starts mid-column (e.g. right
        // after <ruby> or <span>); wrap before it when the next cluster cannot
        // fit instead of clipping the glyph at the bottom edge.
        if(flow.y>flow.line_start_y+0.01&&flow.y+clusters[k].advance>limit+0.01){
          const bool need_pull=k==0&&!pulled_at_k0&&ts.line_break!=3&&
            (line_start_prohibited(first_codepoint(clusters[k].text))||
             (!out.fragments.empty()&&!out.fragments.back().ruby&&
              out.fragments.back().block==flow.block&&
              line_end_prohibited(last_codepoint(out.fragments.back().text))));
          if(need_pull&&try_pull_prev_to_new_column(clusters[k].advance)){
            pulled_at_k0=true;
            continue;
          }
          flow.y=flow.line_start_y;
          flow.x+=v_rl?-node_line:column;
          column=node_line;flow.cur_column_width=node_line;
          flow.line_has_content=false;
          continue;
        }
        // Find the clusters that fit in this column and the last legal
        // break opportunity (kinsoku) before the overflow point.
        std::size_t end=k;
        double y_end=flow.y;
        std::size_t brk=std::string::npos;
        while(end<clusters.size()){
          if(end>k&&y_end+clusters[end].advance>limit+0.01)break;
          y_end+=clusters[end].advance;
          if(preserve&&clusters[end].text=="\n"){++end;break;}
          if(line_break_allowed(clusters,end,ts.line_break,ts.word_break))brk=end+1;
          ++end;
        }
        if(end<clusters.size()&&brk!=std::string::npos&&brk>k){
          if(!ts.overflow_wrap||word_fits(clusters,brk,limit,ts.word_break)){
            end=brk;
            y_end=flow.y;
            for(std::size_t i=k;i<end;++i)y_end+=clusters[i].advance;
          }
        }else if(k==0&&!pulled_at_k0&&end<clusters.size()&&brk==std::string::npos&&
                 flow.y>flow.line_start_y+0.01&&ts.line_break!=3&&
                 (line_start_prohibited(first_codepoint(clusters[end].text))||
                  line_end_prohibited(last_codepoint(clusters[end-1].text)))){
          // Started mid-column (after <ruby>/<span>) with no legal break
          // before a kinsoku-prohibited boundary: wrap this short prefix onto
          // a fresh column so closing punctuation does not start a column alone.
          double run_h=0;
          for(std::size_t i=k;i<=end;++i)run_h+=clusters[i].advance;
          if(run_h<=(limit-flow.line_start_y)+0.01){
            const bool need_pull=line_start_prohibited(first_codepoint(clusters[k].text))||
              (!out.fragments.empty()&&!out.fragments.back().ruby&&
               out.fragments.back().block==flow.block&&
               line_end_prohibited(last_codepoint(out.fragments.back().text)));
            if(need_pull&&try_pull_prev_to_new_column(run_h)){
              pulled_at_k0=true;
              continue;
            }
            if(!line_start_prohibited(first_codepoint(clusters[k].text))){
              pulled_at_k0=true;
              flow.y=flow.line_start_y;
              flow.x+=v_rl?-node_line:column;
              column=node_line;flow.cur_column_width=node_line;
              flow.line_has_content=false;
              continue;
            }
          }
        }
        double pen=flow.y;
        for(std::size_t i=k;i<end;){
          const auto& c=clusters[i];
          if(!c.space){
            if(ts.text_combine_upright&&combine_candidate(c)){
              std::size_t run=i;
              while(run<end&&combine_candidate(clusters[run]))++run;
              if(run-i>=2&&run-i<=4){
                std::string text;
                for(std::size_t j=i;j<run;++j)text+=clusters[j].text;
                const auto shaped=face.shape(text,text::Direction::Horizontal);
                double total=0;
                for(const auto& g:shaped)total+=std::abs(g.x_advance);
                if(total>0&&!shaped.empty()){
                  const double scale=size/total;
                  Fragment f{{flow.x,pen,size,size},clusters[i].src_begin,clusters[run-1].src_end,
                             Writing::vertical,false,{}};
                  f.block=flow.block;f.text=text;f.font_size=size*scale;
                  f.color=color;f.bold=bold;f.italic=italic;f.href=link;
                  f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;
                  f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
                  const double baseline=pen+size*0.8;
                  double gx=flow.x;
                  for(const auto& g:shaped){
                    f.glyphs.push_back({g.id,gx+g.x_offset*scale,baseline-g.y_offset*scale,g.missing});
                    gx+=g.x_advance*scale;
                  }
                  out.fragments.push_back(std::move(f));
                  i=run;
                  pen+=size;
                  flow.last_space=0;
                  continue;
                }
              }
            }
            const double x=flow.x+(column-size)*0.5;
            Fragment f{{x,pen,size,c.advance},c.src_begin,c.src_end,Writing::vertical,false,{}};
            f.block=flow.block;f.text=c.text;f.font_size=size;f.color=color;f.bold=bold;f.italic=italic;f.href=link;f.text_decoration=ts.text_decoration;f.emphasis_style=ts.emphasis_style;f.emphasis_color=ts.emphasis_color_set?ts.emphasis_color:color;f.font_family=flow.font_family;
            double gy=pen;
            for(const auto& g:c.glyphs){
              f.glyphs.push_back({g.id,x+size*0.5+g.x_offset,gy-g.y_offset,g.missing,g.fallback_slot});
              gy+=std::abs(g.y_advance);
            }
            out.fragments.push_back(std::move(f));
          }
          const bool at_start=pen<=0.0;
          if(!c.space||!at_start||preserve)pen+=c.advance;
          if(c.overhang_space){if(!at_start)flow.last_space+=c.advance;}
          else flow.last_space=0;
          ++i;
        }
        flow.y=pen;
        if(end<clusters.size()){
          k=end;
          if(!preserve)while(k<clusters.size()&&clusters[k].space)++k;
          flow.y=flow.line_start_y;
          flow.x+=v_rl?-node_line:column;
          column=node_line;flow.cur_column_width=node_line;
          flow.line_has_content=false;
        }else{
          k=end;
        }
      }
      flow.last_line=column;
    }
    if(out.fragments.size()>frags_before)flow.line_has_content=true;
    return;
  }
  if(n.kind==Node::Kind::element&&!is_block&&box_horizontal&&box_style.padding_left>0){
    const double pl=box_style.padding_left*flow.font_scale;
    if(flow.line_has_content||flow.x<=flow.line_start_x+0.01)flow.x+=pl;
  }
  for(const auto& c:n.children)shaped_visit(*c,out,w,h,flow,mode,size,color,bold,italic,link,lookup,resolve_resource,image_size);
  if(n.kind==Node::Kind::element&&!is_block&&box_horizontal){
    const double sc=flow.font_scale;
    const bool has_inline_bg=(box_style.background_color&0xffu)!=0||(box_style.background_gradient_color&0xffu)!=0;
    if(has_inline_bg&&out.fragments.size()>span_frag_begin){
      const double p_l=box_style.padding_left*sc,p_r=box_style.padding_right*sc;
      const double p_t=box_style.padding_top*sc,p_b=box_style.padding_bottom*sc;
      const double rad=box_style.border_radius*sc;
      std::size_t a=span_frag_begin;
      while(a<out.fragments.size()){
        const double line_y=out.fragments[a].bounds.y;
        std::size_t b=a+1;
        while(b<out.fragments.size()&&std::abs(out.fragments[b].bounds.y-line_y)<0.5)++b;
        double min_x=out.fragments[a].bounds.x,max_x=min_x+out.fragments[a].bounds.width;
        for(std::size_t k=a+1;k<b;++k){
          min_x=std::min(min_x,out.fragments[k].bounds.x);
          max_x=std::max(max_x,out.fragments[k].bounds.x+out.fragments[k].bounds.width);
        }
        const auto& f0=out.fragments[a];
        const auto fm=face_for(flow,lookup,f0.font_size>0?f0.font_size:size,f0.bold,f0.italic).metrics();
        const double baseline=f0.glyphs.empty()?(f0.bounds.y+f0.bounds.height*0.75):f0.glyphs.front().baseline_y;
        const double box_t=baseline-fm.ascent-p_t-1.0;
        const double box_b=baseline+fm.descent+p_b+1.0;
        const Rect rect{min_x-p_l,box_t,(max_x-min_x)+p_l+p_r,std::max(1.0,box_b-box_t)};
        if((box_style.background_color&0xffu)!=0)
          out.boxes.push_back({rect,f0.block,box_style.background_color,rad,a,b});
        if((box_style.background_gradient_color&0xffu)!=0&&box_style.background_gradient_stop>0){
          const double gh=rect.height*box_style.background_gradient_stop;
          out.boxes.push_back({{rect.x,rect.y+rect.height-gh,rect.width,gh},f0.block,box_style.background_gradient_color,rad,a,b});
        }
        a=b;
      }
    }
    if(box_style.padding_right>0&&flow.line_has_content)flow.x+=box_style.padding_right*sc;
  }
  if(wants_box&&(!is_block||!box_horizontal)){
    const double height=content_line>0?content_line:size*1.2;
    const double bl=box_style.border_left*flow.font_scale;
    const double br=box_style.border_right*flow.font_scale;
    const double bt=box_style.border_top*flow.font_scale;
    const double bb=box_style.border_bottom*flow.font_scale;
    if(box_horizontal){
      if(bl>0)out.boxes.push_back({{content_x-bl,content_y-bt,bl,height+bt+bb},flow.block,box_style.border_left_color});
      if(br>0)out.boxes.push_back({{flow.x,content_y-bt,br,height+bt+bb},flow.block,box_style.border_right_color});
      if(bt>0)out.boxes.push_back({{content_x-bl,content_y-bt,flow.x-content_x+bl+br,bt},flow.block,box_style.border_top_color});
      if(bb>0)out.boxes.push_back({{content_x-bl,content_y+height,flow.x-content_x+bl+br,bb},flow.block,box_style.border_bottom_color});
    }else{
      const double width=content_line>0?content_line:size*1.2;
      if(bt>0)out.boxes.push_back({{content_x,content_y-bt,width,bt},flow.block,box_style.border_top_color});
      if(bb>0)out.boxes.push_back({{content_x,flow.y,width,bb},flow.block,box_style.border_bottom_color});
      const double vheight=std::max(0.0,flow.y-content_y);
      if(bl>0)out.boxes.push_back({{content_x-bl,content_y,bl,vheight},flow.block,box_style.border_left_color});
      if(br>0)out.boxes.push_back({{content_x+width,content_y,br,vheight},flow.block,box_style.border_right_color});
    }
  }
  // An inline element in vertical text stays in the current column; moving
  // to a new column here broke every sentence at each <span>/<a>/<em>.
  if(is_block){
    const bool rl=mode==WritingMode::vertical_rl;
    const double sc=flow.font_scale;
    if((has_block_bg||wants_box)&&box_horizontal){
      const double pb=box_style.padding_bottom*sc,bb=box_style.border_bottom*sc;
      double content_bot=flow.y+(flow.line_has_content?(flow.last_line>0?flow.last_line:(content_line>0?content_line:size*1.2)):0.0);
      for(std::size_t fi=span_frag_begin;fi<out.fragments.size();++fi)
        content_bot=std::max(content_bot,out.fragments[fi].bounds.y+out.fragments[fi].bounds.height);
      for(std::size_t ii=bg_img_begin;ii<out.images.size();++ii)
        content_bot=std::max(content_bot,out.images[ii].bounds.y+out.images[ii].bounds.height);
      const double total_h=std::max(0.0,(content_bot+pb+bb)-box_top_y);
      const int target_block=out.fragments.size()>span_frag_begin?out.fragments[span_frag_begin].block:flow.block;
      if(bg_box_idx!=std::size_t(-1)){
        out.boxes[bg_box_idx].rect.height=total_h;
        out.boxes[bg_box_idx].block=target_block;
      }
      if(grad_box_idx!=std::size_t(-1)){
        const double gh=total_h*box_style.background_gradient_stop;
        out.boxes[grad_box_idx].rect.y=box_top_y+total_h-gh;
        out.boxes[grad_box_idx].rect.height=gh;
        out.boxes[grad_box_idx].block=target_block;
      }
      if(wants_box){
        const double bl=box_style.border_left*sc;
        const double br=box_style.border_right*sc;
        const double bt=box_style.border_top*sc;
        const double bw=std::max(0.0,box_right_x-box_left_x);
        if(bl>0)out.boxes.push_back({{box_left_x,box_top_y,bl,total_h},target_block,box_style.border_left_color});
        if(br>0)out.boxes.push_back({{box_right_x-br,box_top_y,br,total_h},target_block,box_style.border_right_color});
        if(bt>0)out.boxes.push_back({{box_left_x,box_top_y,bw,bt},target_block,box_style.border_top_color});
        if(bb>0)out.boxes.push_back({{box_left_x,box_top_y+total_h-bb,bw,bb},target_block,box_style.border_bottom_color});
      }
    }
    const double end_inset=(box_horizontal?box_style.padding_bottom+box_style.border_bottom
                                          :(rl?box_style.padding_left+box_style.border_left
                                              :box_style.padding_right+box_style.border_right))*sc;
    const double block_end_margin=(box_horizontal?box_style.margin_bottom:(rl?box_style.margin_left:box_style.margin_right))*sc;
    // CSS 2.1 §8.3.1: when a container block has no block-end padding or
    // border, its last child's block-end margin collapses with the parent's
    // instead of being overwritten with 0.
    flow.prev_block_end_margin=end_inset>0?block_end_margin:std::max(flow.prev_block_end_margin,block_end_margin);
    if(box_horizontal)flow.y+=end_inset;
    else flow.x+=rl?-end_inset:end_inset;
    flow.inline_limit=saved_inline_limit;
  }
}
}
const Node* find_principal_body(const Node& node){
  if(node.kind==Node::Kind::element&&node.tag=="body")return &node;
  for(const auto& child:node.children)
    if(const auto* found=find_principal_body(*child))return found;
  return nullptr;
}

WritingMode principal_writing_mode(const Node& root){
  const Node* body=find_principal_body(root);
  return style_of(body?*body:root).writing;
}

namespace {
void shift_fragment(Fragment& f,bool vertical,double delta){
  if(vertical)f.bounds.y+=delta;else f.bounds.x+=delta;
  for(auto& g:f.glyphs){
    if(vertical)g.baseline_y+=delta;else g.pen_x+=delta;
  }
}
} // namespace

// Aligns finished lines inside each block. Horizontal text aligns along x,
// vertical text along y. Justify stretches every line but the last one by
// spreading the remaining inline space across the line's gaps; it also
// justifies CJK text that has no spaces. Ruby annotations follow their base.
void apply_text_alignment(LayoutResult& out,double width,double height,bool rtl,
                          const std::vector<FloatRect>& floats){
  int max_block=0;
  bool any_aligned=false;
  for(const auto& b:out.blocks){
    if(b.id>max_block)max_block=b.id;
    if(b.text_align!=0)any_aligned=true;
  }
  if(!any_aligned)return;
  const std::size_t bslots=std::size_t(max_block)+1;
  std::vector<int> align(bslots,0);
  std::vector<const BlockInfo*> block_info(bslots,nullptr);
  for(const auto& b:out.blocks){
    if(b.id>0){align[std::size_t(b.id)]=b.text_align;block_info[std::size_t(b.id)]=&b;}
  }
  std::vector<std::vector<std::size_t>> frags_by_block(bslots);
  std::vector<std::vector<std::size_t>> imgs_by_block(bslots);
  std::vector<int> active_blocks;
  std::vector<bool> vertical(out.fragments.size(),false);
  for(std::size_t i=0;i<out.fragments.size();++i){
    const auto& f=out.fragments[i];
    if(f.ruby||f.block<=0||std::size_t(f.block)>=bslots)continue;
    if(align[std::size_t(f.block)]==0)continue;
    vertical[i]=f.writing==Writing::vertical;
    auto& bucket=frags_by_block[std::size_t(f.block)];
    if(bucket.empty())active_blocks.push_back(f.block);
    bucket.push_back(i);
  }
  for(std::size_t i=0;i<out.images.size();++i){
    const auto& im=out.images[i];
    if(!im.is_inline||im.block<=0||std::size_t(im.block)>=bslots)continue;
    if(align[std::size_t(im.block)]==0)continue;
    imgs_by_block[std::size_t(im.block)].push_back(i);
  }
  std::vector<double> shift(out.fragments.size(),0.0);
  for(const int block:active_blocks){
    auto& all=frags_by_block[std::size_t(block)];
    const auto& blk_imgs=imgs_by_block[std::size_t(block)];
    const int mode=align[std::size_t(block)];
    // Group into lines/columns by overlap on the block axis, like the
    // fragmenter: exact-axis keys split mixed-size runs (drop caps, shifted
    // inline runs) into bogus one-fragment lines that then align wrongly.
    std::sort(all.begin(),all.end(),[&](std::size_t a,std::size_t b){
      const double aa=vertical[a]?out.fragments[a].bounds.x:out.fragments[a].bounds.y;
      const double bb=vertical[b]?out.fragments[b].bounds.x:out.fragments[b].bounds.y;
      return aa<bb;
    });
    std::vector<std::vector<std::size_t>> lines;
    std::vector<double> line_starts,line_ends;
    for(const std::size_t i:all){
      const auto& f=out.fragments[i];
      const double a=vertical[i]?f.bounds.x:f.bounds.y;
      const double e=a+(vertical[i]?f.bounds.width:f.bounds.height);
      if(lines.empty()||a>=line_ends.back()-0.01){
        lines.push_back({i});line_starts.push_back(a);line_ends.push_back(e);
      }else{
        lines.back().push_back(i);
        line_starts.back()=std::min(line_starts.back(),a);
        line_ends.back()=std::max(line_ends.back(),e);
      }
    }
    // In vertical-rl the last column is the leftmost one, so reading order is
    // descending x. Justifying the rightmost column instead stretches the last
    // (short) column of every paragraph across the whole page height.
    const bool vertical_block=!all.empty()&&vertical[all.front()];
    const std::size_t last=(vertical_block&&rtl)?0:lines.size()-1;
    for(std::size_t gi=0;gi<lines.size();++gi){
      auto& idxs=lines[gi];
      std::sort(idxs.begin(),idxs.end(),[&](std::size_t a,std::size_t b){
        return vertical[a]?out.fragments[a].bounds.y<out.fragments[b].bounds.y
                          :out.fragments[a].bounds.x<out.fragments[b].bounds.x;
      });
      const bool v=vertical[idxs.front()];
      // Collect inline images (e.g. gaiji) that sit on this line/column so
      // alignment shifts them together with the surrounding text fragments.
      std::vector<std::size_t> line_imgs;
      if(!blk_imgs.empty()){
        const double ls=line_starts[gi],le=line_ends[gi];
        for(const std::size_t ii:blk_imgs){
          const auto& ib=out.images[ii].bounds;
          const double ia=v?ib.x:ib.y;
          const double ie=ia+(v?ib.width:ib.height);
          if(ia<le-0.01&&ie>ls+0.01)line_imgs.push_back(ii);
        }
      }
      double start=v?out.fragments[idxs.front()].bounds.y:out.fragments[idxs.front()].bounds.x;
      double end=start;
      for(const auto i:idxs){
        const auto& b=out.fragments[i].bounds;
        end=std::max(end,v?b.y+b.height:b.x+b.width);
      }
      for(const auto ii:line_imgs){
        const auto& b=out.images[ii].bounds;
        start=std::min(start,v?b.y:b.x);
        end=std::max(end,v?b.y+b.height:b.x+b.width);
      }
      const BlockInfo* info=block_info[std::size_t(block)];
      double origin=info?info->origin:0.0;
      double extent=(info&&info->limit>0)?info->limit:(v?height:width);
      // CSS 2.1 §9.5: horizontal line boxes beside floats shorten to clear the float.
      if(!v&&!floats.empty()){
        const double ly=out.fragments[idxs.front()].bounds.y;
        const double lh=std::max(1.0,out.fragments[idxs.front()].bounds.height);
        for(const auto& fl:floats){
          if(ly<fl.bottom-0.01&&ly+lh>fl.top+0.01){
            if(origin>=fl.left_edge-1.0&&extent<=fl.right_edge+1.0)continue;
            if(!fl.right)origin=std::max(origin,fl.right_edge);
            else extent=std::min(extent,fl.left_edge);
          }
        }
      }
      const double span=std::max(1.0,extent-origin);
      if(mode==3){
        if(gi==last||idxs.size()+line_imgs.size()<2)continue;
        const bool rtl_block=!v&&info&&info->direction==1;
        // Only a genuinely full line may be stretched. A line that ends far
        // short is the end of a paragraph (or a dangling punctuation column in
        // vertical text); justifying it spreads a few characters across the
        // whole page, which is what broke lines with emphasis dots.
        const bool hangul_line=!v&&std::any_of(idxs.begin(),idxs.end(),[&](std::size_t fi){
          const std::uint32_t cp=first_codepoint(out.fragments[fi].text);
          return cp>=0xac00&&cp<=0xd7a3;
        });
        std::size_t cjk_count=0;
        if(!v){
          for(const auto fi:idxs){
            const std::uint32_t cp=first_codepoint(out.fragments[fi].text);
            if((cp>=0x3000&&cp<=0x30ff)||(cp>=0x3400&&cp<=0x4dbf)||
               (cp>=0x4e00&&cp<=0x9fff)||(cp>=0xf900&&cp<=0xfaff)||
               (cp>=0xff00&&cp<=0xffef)||(cp>=0x20000&&cp<=0x2fa1f)){
              ++cjk_count;
            }
          }
        }
        const double slack=rtl_block?start-origin:extent-end;
        if(slack<=0.5||slack>span*0.25)continue;
        if(!line_imgs.empty()){
          struct LineItem { bool is_img; std::size_t idx; double pos; };
          std::vector<LineItem> items;
          items.reserve(idxs.size()+line_imgs.size());
          for(const auto fi:idxs){
            const auto& b=out.fragments[fi].bounds;
            items.push_back({false,fi,v?b.y:b.x});
          }
          for(const auto ii:line_imgs){
            const auto& b=out.images[ii].bounds;
            items.push_back({true,ii,v?b.y:b.x});
          }
          std::sort(items.begin(),items.end(),[](const LineItem& a,const LineItem& b){return a.pos<b.pos;});
          for(std::size_t j=0;j<items.size();++j){
            const double frac=items.size()>1?double(j)/double(items.size()-1):0.0;
            const double wgt=rtl_block?1.0-frac:frac;
            const double delta=rtl_block?-slack*wgt:slack*wgt;
            if(delta==0)continue;
            if(items[j].is_img){
              auto& b=out.images[items[j].idx].bounds;
              if(v)b.y+=delta;else b.x+=delta;
            }else{
              shift_fragment(out.fragments[items[j].idx],v,delta);
              shift[items[j].idx]=delta;
            }
          }
          continue;
        }
        // Space-delimited scripts (Latin/European, Hangul, Arabic/RTL) justify
        // by expanding inter-word spaces rather than stretching letter spacing;
        // CJK ideographs/kana justify between characters. Physical advance gaps
        // between adjacent fragments mark skipped space clusters accurately
        // across inline tags (e.g. <i>) and both LTR and RTL runs.
        std::vector<double> weights(idxs.size(),0.0);
        bool gap_weighted=false;
        if(!v&&(hangul_line||rtl_block||cjk_count*2<idxs.size())){
          std::vector<double> gaps(idxs.size(),0.0); // word-space gap before fragment j (sorted order)
          double total_gap=0;
          for(std::size_t j=1;j<idxs.size();++j){
            const auto& prev=out.fragments[idxs[j-1]];
            const auto& cur=out.fragments[idxs[j]];
            const double phys_gap=cur.bounds.x-(prev.bounds.x+prev.bounds.width);
            if(phys_gap>0.5){
              gaps[j]=1.0;
              total_gap+=1.0;
            }
          }
          if(total_gap>0){
            gap_weighted=true;
            if(rtl_block){
              double suffix=0;
              for(std::size_t jj=idxs.size();jj-- > 0;){
                weights[jj]=suffix/total_gap;
                if(jj>0)suffix+=gaps[jj];
              }
            }else{
              double cum=0;
              for(std::size_t j=0;j<idxs.size();++j){
                cum+=gaps[j];
                weights[j]=cum/total_gap;
              }
            }
          }
        }
        if(!gap_weighted){
          for(std::size_t j=0;j<idxs.size();++j){
            const double frac=idxs.size()>1?double(j)/double(idxs.size()-1):0.0;
            weights[j]=rtl_block?1.0-frac:frac;
          }
        }
        for(std::size_t j=0;j<idxs.size();++j){
          const double delta=rtl_block?-slack*weights[j]:slack*weights[j];
          if(delta==0)continue;
          shift_fragment(out.fragments[idxs[j]],v,delta);
          shift[idxs[j]]=delta;
        }
      }else{
        const double line_width=end-start;
        const double target=mode==1?origin+(span-line_width)*0.5:extent-line_width;
        const double delta=target-start;
        if(std::abs(delta)<=0.01)continue;
        for(const auto i:idxs){
          shift_fragment(out.fragments[i],v,delta);
          shift[i]=delta;
        }
        for(const auto ii:line_imgs){
          auto& b=out.images[ii].bounds;
          if(v)b.y+=delta;else b.x+=delta;
        }
      }
    }
  }
  for(std::size_t i=0;i<out.fragments.size();++i){
    auto& f=out.fragments[i];
    if(!f.ruby||!f.base_fragment||*f.base_fragment>=shift.size())continue;
    const double delta=shift[*f.base_fragment];
    if(delta==0)continue;
    shift_fragment(f,f.writing==Writing::vertical,delta);
  }
  for(auto& b:out.boxes){
    if(b.frag_end<=b.frag_begin||b.frag_end>out.fragments.size())continue;
    const double d_start=shift[b.frag_begin];
    const double d_end=shift[b.frag_end-1];
    b.rect.x+=d_start;
    if(d_end!=d_start)b.rect.width=std::max(1.0,b.rect.width+(d_end-d_start));
  }
}

LayoutResult layout_shaped_document(const Node& root,double width,double height,const FontLookup& lookup,
                                    const ResourceResolver& resolve_resource,const ImageSizeLookup& image_size,
                                    double page_width,double page_height,
                                    double font_scale,std::uint32_t text_color,bool snap_pages,
                                    const FamilyFontLookup& font_for_family,
                                    double css_px_scale,
                                    const FallbackFontLookup& fallback_font,
                                    bool has_text_color){
  clear_style_cache();
  LayoutResult r;if(width<=0||height<=0)throw std::invalid_argument("viewport dimensions must be positive");
  Flow flow{};flow.page_w=page_width>0?page_width:width;flow.page_h=page_height>0?page_height:height;
  flow.font_scale=font_scale>0?font_scale:1.0;
  flow.css_px_scale=css_px_scale>0?css_px_scale:flow.font_scale;
  flow.text_color=text_color;flow.has_text_color=has_text_color;flow.snap_pages=snap_pages;
  flow.family_lookup=font_for_family?&font_for_family:nullptr;
  flow.fallback_lookup=fallback_font?&fallback_font:nullptr;
  {
    // One post-order pass marking every node whose subtree contains <ruby>.
    std::unordered_set<const Node*> ruby_nodes;
    const std::function<bool(const Node&)> mark=[&](const Node& node)->bool{
      bool has=node.kind==Node::Kind::element&&node.tag=="ruby"&&ruby_has_visible_ann(node);
      for(const auto& ch:node.children)if(mark(*ch))has=true;
      if(has)ruby_nodes.insert(&node);
      return has;
    };
    mark(root);
    flow.ruby_nodes=&ruby_nodes;
    shaped_visit(root,r,width,height,flow,WritingMode::horizontal_tb,16,0x000000ffu,false,false,std::string{},lookup,resolve_resource,image_size);
    flow.ruby_nodes=nullptr;
  }
  apply_text_alignment(r,width,height,
                       principal_writing_mode(root)==WritingMode::vertical_rl,
                       flow.floats);
  if(flow.clipped)r.diagnostics.push_back("content exceeded the single-page viewport and was clipped");
  return r;
}
}
