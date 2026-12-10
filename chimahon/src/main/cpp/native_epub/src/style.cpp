#include "style.hpp"
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <sstream>
#include <tuple>
#include <unordered_map>
namespace epub { namespace {
struct Decl { std::string value; bool important{}; };
struct Rule { std::string selector; std::vector<std::pair<std::string,Decl>> declarations; int ids{}, classes{}, tags{}, order{};
  // Selector parsed once at stylesheet load; matching runs per node, so
  // re-splitting the selector string on every node was measurable waste.
  std::vector<std::string> parts; std::vector<char> combs; };
// Rules bucketed by the key of their rightmost compound (id > class > tag),
// so per node only plausible rules are tested instead of the whole sheet.
// Publisher stylesheets carry thousands of class rules; testing every one
// against every node dominated chapter-open time.
struct RuleIndex {
  std::unordered_map<std::string, std::vector<std::size_t>> by_tag, by_class, by_id;
  std::vector<std::size_t> universal;
};
RuleIndex build_rule_index(const std::vector<Rule>& rules){
  RuleIndex idx;
  for(std::size_t i=0;i<rules.size();++i){
    const Rule& r=rules[i];
    if(r.parts.empty()){idx.universal.push_back(i);continue;}
    const std::string& last=r.parts.back();
    auto p=last.find_first_of(".#");
    const std::string_view tag(last.data(),p==std::string::npos?last.size():p);
    std::string id,cls;
    while(p<last.size()){
      const char k=last[p++];
      auto e=last.find_first_of(".#",p);
      if(e==std::string::npos)e=last.size();
      const std::string_view v(last.data()+p,e-p);
      if(k=='#'&&id.empty())id=std::string(v);
      else if(k=='.'&&cls.empty())cls=std::string(v);
      p=e;
    }
    if(!id.empty())idx.by_id[std::move(id)].push_back(i);
    else if(!cls.empty())idx.by_class[std::move(cls)].push_back(i);
    else if(!tag.empty()&&tag!="*")idx.by_tag[std::string(tag)].push_back(i);
    else idx.universal.push_back(i);
  }
  return idx;
}
std::string trim(std::string s){auto a=s.find_first_not_of(" \t\r\n");if(a==s.npos)return{};auto b=s.find_last_not_of(" \t\r\n");return s.substr(a,b-a+1);}
std::string lower(std::string s){for(char&c:s)c=char(std::tolower((unsigned char)c));return s;}
bool supported(const std::string&s){
  static const char* const kPseudos[]={"first-child","last-child","only-child",
    "first-of-type","last-of-type","only-of-type","nth-child","nth-last-child",
    "nth-of-type","nth-last-of-type","empty","root","lang","not",
    "link","visited","hover","active","focus"};
  int paren=0,brack=0;char quote=0;
  for(std::size_t i=0;i<s.size();++i){
    const char c=s[i];
    if(quote){if(c==quote)quote=0;continue;}
    if(c=='"'||c=='\''){quote=c;continue;}
    if(c=='('){++paren;continue;}
    if(c==')'){if(--paren<0)return false;continue;}
    if(c=='['){++brack;continue;}
    if(c==']'){if(--brack<0)return false;continue;}
    if(paren||brack)continue;
    if(c=='+'||c=='~')return false;
    if(c==':'){
      if(i+1<s.size()&&s[i+1]==':')return false; // pseudo-elements unsupported
      std::size_t j=i+1;
      while(j<s.size()&&(std::islower((unsigned char)s[j])||s[j]=='-'))++j;
      const std::string_view name(s.data()+i+1,j-(i+1));
      bool ok=false;
      for(const char* allowed:kPseudos)if(name==allowed){ok=true;break;}
      if(!ok)return false;
      i=j-1;
    }
  }
  return paren==0&&brack==0&&!quote;
}
std::string_view trim_view(std::string_view v){
  while(!v.empty()&&(v.front()==' '||v.front()=='\t'||v.front()=='\r'||v.front()=='\n'))v.remove_prefix(1);
  while(!v.empty()&&(v.back()==' '||v.back()=='\t'||v.back()=='\r'||v.back()=='\n'))v.remove_suffix(1);
  return v;
}
std::pair<int,int> parse_nth(std::string_view a){
  std::string t;
  for(char c:a)if(c!=' '&&c!='\t')t.push_back(char(std::tolower((unsigned char)c)));
  if(t=="odd")return{2,1};
  if(t=="even")return{2,0};
  const auto npos=t.find('n');
  if(npos==std::string::npos){
    try{return{0,std::stoi(t)};}catch(...){return{0,-1000000};}
  }
  int coeff=1;
  const std::string head=t.substr(0,npos);
  if(head=="-"||head=="-1")coeff=-1;
  else if(!head.empty()&&head!="+")try{coeff=std::stoi(head);}catch(...){coeff=1;}
  int b=0;
  const std::string tail=t.substr(npos+1);
  if(!tail.empty())try{b=std::stoi(tail);}catch(...){b=0;}
  return{coeff,b};
}
bool nth_matches(int pos,std::pair<int,int> ab){
  const int a=ab.first,b=ab.second;
  if(a==0)return pos==b;
  const int d=pos-b;
  return d%a==0&&d/a>=0;
}
bool match_pseudo(const Node& n,const std::string& name,const std::string& arg,bool has_arg);

bool has_class(const Node& n,std::string_view c){
  const std::string_view cls=n.attr_view("class");
  std::size_t i=0;
  while(i<cls.size()){
    while(i<cls.size()&&(cls[i]==' '||cls[i]=='\t'||cls[i]=='\r'||cls[i]=='\n'))++i;
    std::size_t j=i;
    while(j<cls.size()&&cls[j]!=' '&&cls[j]!='\t'&&cls[j]!='\r'&&cls[j]!='\n')++j;
    if(cls.substr(i,j-i)==c)return true;
    i=j;
  }
  return false;
}
bool compound(const Node& n,const std::string&q){
  if(q.empty())return false;
  auto p=q.find_first_of(".#[:");
  const std::string_view tag(q.data(),p==std::string::npos?q.size():p);
  if(!tag.empty()&&tag!="*"&&tag!=n.tag)return false;
  if(p==std::string::npos)return true;
  while(p<q.size()){
    const char k=q[p++];
    if(k=='.'||k=='#'){
      auto e=p;
      while(e<q.size()&&q[e]!='.'&&q[e]!='#'&&q[e]!='['&&q[e]!=':')++e;
      const std::string_view v(q.data()+p,e-p);
      if(v.empty())return false;
      if(k=='#'&&n.attr_view("id")!=v)return false;
      if(k=='.'&&!has_class(n,v))return false;
      p=e;
      continue;
    }
    if(k=='['){
      std::size_t e=p;char quote=0;
      while(e<q.size()){
        const char c=q[e];
        if(quote){if(c==quote)quote=0;}
        else if(c=='"'||c=='\'')quote=c;
        else if(c==']')break;
        ++e;
      }
      if(e>=q.size())return false;
      std::string_view inner=trim_view(std::string_view(q.data()+p,e-p));
      // name
      std::size_t ni=0;
      while(ni<inner.size()&&inner[ni]!=' '&&inner[ni]!='\t'&&inner[ni]!='~'&&inner[ni]!='|'&&
            inner[ni]!='^'&&inner[ni]!='$'&&inner[ni]!='*'&&inner[ni]!='=')++ni;
      const std::string_view attr_name=inner.substr(0,ni);
      while(ni<inner.size()&&(inner[ni]==' '||inner[ni]=='\t'))++ni;
      std::string_view op, value;
      bool insensitive=false;
      if(ni<inner.size()){
        if(inner[ni]=='='){op="=";++ni;}
        else if(ni+1<inner.size()&&inner[ni+1]=='='){
          op=inner.substr(ni,2);ni+=2;
        }else return false;
        while(ni<inner.size()&&(inner[ni]==' '||inner[ni]=='\t'))++ni;
        value=trim_view(inner.substr(ni));
        // trailing case-insensitivity flag: [attr="x" i]
        if(value.size()>=2&&(value.back()=='i'||value.back()=='I')){
          const std::string_view core=trim_view(value.substr(0,value.size()-1));
          if(!core.empty()&&(core.back()=='"'||core.back()=='\'')){
            insensitive=true;value=core;
          }
        }
        if(value.size()>=2&&((value.front()=='"'&&value.back()=='"')||(value.front()=='\''&&value.back()=='\'')))
          value=value.substr(1,value.size()-2);
      }
      const auto it=n.attrs.find(std::string(attr_name));
      if(it==n.attrs.end())return false;
      if(!op.empty()){
        const std::string actual_raw=it->second;
        std::string_view actual(actual_raw);
        std::string lowered_actual, lowered_value;
        if(insensitive){
          lowered_actual=lower(actual_raw);
          lowered_value=lower(std::string(value));
          actual=lowered_actual;
          value=lowered_value;
        }
        bool ok=false;
        if(op=="=")ok=actual==value;
        else if(op=="~="){
          std::size_t i=0;
          while(i<actual.size()){
            while(i<actual.size()&&(actual[i]==' '||actual[i]=='\t'||actual[i]=='\r'||actual[i]=='\n'))++i;
            std::size_t j=i;
            while(j<actual.size()&&actual[j]!=' '&&actual[j]!='\t'&&actual[j]!='\r'&&actual[j]!='\n')++j;
            if(actual.substr(i,j-i)==value){ok=true;break;}
            i=j;
          }
        }else if(op=="|=")ok=actual==value||(actual.size()>value.size()&&actual.substr(0,value.size())==value&&actual[value.size()]=='-');
        else if(op=="^=")ok=!value.empty()&&actual.size()>=value.size()&&actual.substr(0,value.size())==value;
        else if(op=="$=")ok=!value.empty()&&actual.size()>=value.size()&&actual.substr(actual.size()-value.size())==value;
        else if(op=="*=")ok=!value.empty()&&actual.find(value)!=std::string_view::npos;
        if(!ok)return false;
      }
      p=e+1;
      continue;
    }
    if(k==':'){
      auto e=p;
      while(e<q.size()&&(std::islower((unsigned char)q[e])||q[e]=='-'))++e;
      const std::string name=q.substr(p,e-p);
      p=e;
      std::string arg;
      bool has_arg=false;
      if(p<q.size()&&q[p]=='('){
        int depth=0;char quote2=0;std::size_t close=p;
        for(;close<q.size();++close){
          const char c=q[close];
          if(quote2){if(c==quote2)quote2=0;continue;}
          if(c=='"'||c=='\''){quote2=c;continue;}
          if(c=='(')++depth;
          else if(c==')'&&--depth==0)break;
        }
        if(close>=q.size())return false;
        arg=q.substr(p+1,close-p-1);
        has_arg=true;
        p=close+1;
      }
      if(!match_pseudo(n,name,arg,has_arg))return false;
      continue;
    }
    return false;
  }
  return true;
}
bool match_pseudo(const Node& n,const std::string& name,const std::string& arg,bool has_arg){
  if(name=="root")return n.tag=="html";
  // Static layout has no pointer/keyboard state: :hover/:active/:focus
  // never match, while :link/:visited match any real link.
  if(name=="hover"||name=="active"||name=="focus")return false;
  if(name=="link"||name=="visited")
    return (n.tag=="a"||n.tag=="area")&&!n.attr_view("href").empty();
  if(name=="empty"){
    for(const auto& ch:n.children){
      if(ch->kind==Node::Kind::element)return false;
      if(ch->kind==Node::Kind::text)for(char c:ch->text)if(c!=' '&&c!='\t'&&c!='\r'&&c!='\n')return false;
    }
    return true;
  }
  if(name=="lang"){
    if(!has_arg)return false;
    const std::string want=lower(trim(arg));
    for(const Node* a=&n;a;a=a->parent){
      std::string_view v=a->attr_view("xml:lang");
      if(v.empty())v=a->attr_view("lang");
      if(!v.empty()){
        const std::string have=lower(std::string(v));
        return have==want||(have.size()>want.size()&&have.compare(0,want.size(),want)==0&&have[want.size()]=='-');
      }
    }
    return false;
  }
  if(name=="not"){
    if(!has_arg)return false;
    const std::string inner=trim(arg);
    // Combinators inside :not() stay unsupported (never matches).
    if(inner.find_first_of(" >+~\t")!=std::string::npos)return false;
    return !compound(n,inner);
  }
  if(n.kind!=Node::Kind::element||!n.parent)return false;
  std::vector<const Node*> sibs, typed;
  for(const auto& ch:n.parent->children){
    if(ch->kind!=Node::Kind::element)continue;
    sibs.push_back(ch.get());
    if(ch->tag==n.tag)typed.push_back(ch.get());
  }
  auto index_of=[&](const std::vector<const Node*>& v){
    for(std::size_t i=0;i<v.size();++i)if(v[i]==&n)return int(i)+1;
    return 0;
  };
  const int pos=index_of(sibs), tpos=index_of(typed);
  if(pos==0)return false;
  if(name=="first-child")return pos==1;
  if(name=="last-child")return pos==int(sibs.size());
  if(name=="only-child")return sibs.size()==1;
  if(name=="first-of-type")return tpos==1;
  if(name=="last-of-type")return tpos==int(typed.size());
  if(name=="only-of-type")return typed.size()==1;
  if(!has_arg)return false;
  const auto ab=parse_nth(arg);
  if(name=="nth-child")return nth_matches(pos,ab);
  if(name=="nth-last-child")return nth_matches(int(sibs.size())-pos+1,ab);
  if(name=="nth-of-type")return nth_matches(tpos,ab);
  if(name=="nth-last-of-type")return nth_matches(int(typed.size())-tpos+1,ab);
  return false;
}
// Split a selector into compounds and the combinators between them
// ('>' child, ' ' descendant). Sibling combinators stay unsupported.
void split_selector(const std::string&sel,std::vector<std::string>&parts,std::vector<char>&combs){
  std::size_t i=0;char pending=' ';
  while(i<sel.size()){
    while(i<sel.size()&&(sel[i]==' '||sel[i]=='\t'))++i;
    if(i>=sel.size())break;
    if(sel[i]=='>'){pending='>';++i;continue;}
    std::size_t j=i;int paren=0,brack=0;char quote=0;
    while(j<sel.size()){
      const char c=sel[j];
      if(quote){if(c==quote)quote=0;}
      else if(c=='"'||c=='\'')quote=c;
      else if(c=='(')++paren;
      else if(c==')'){if(paren>0)--paren;}
      else if(c=='[')++brack;
      else if(c==']'){if(brack>0)--brack;}
      else if(paren==0&&brack==0&&(c==' '||c=='\t'||c=='>'))break;
      ++j;
    }
    if(!parts.empty())combs.push_back(pending);
    parts.push_back(sel.substr(i,j-i));
    pending=' ';i=j;
  }
}
bool matches_parts(const Node&n,const std::vector<std::string>&ps,const std::vector<char>&combs);
bool matches(const Node&n,const std::string&sel){
  if(!supported(sel))return false;
  std::vector<std::string> ps;std::vector<char> combs;split_selector(sel,ps,combs);
  return matches_parts(n,ps,combs);
}
bool matches_parts(const Node&n,const std::vector<std::string>&ps,const std::vector<char>&combs){
  if(ps.empty()||combs.size()+1!=ps.size()||!compound(n,ps.back()))return false;
  const Node*a=n.parent;
  for(int i=int(ps.size())-2;i>=0;--i){
    if(combs[size_t(i)]=='>'){
      if(!a||!compound(*a,ps[size_t(i)]))return false;
      a=a->parent;
    }else{
      while(a&&!compound(*a,ps[size_t(i)]))a=a->parent;
      if(!a)return false;
      a=a->parent;
    }
  }
  return true;
}
std::tuple<int,int,int> specificity(const std::string&s){
  int a=0,b=0,c=0;
  int paren=0,brack=0;char quote=0;
  for(std::size_t i=0;i<s.size();++i){
    const char ch=s[i];
    if(quote){if(ch==quote)quote=0;continue;}
    if(ch=='"'||ch=='\''){quote=ch;continue;}
    if(ch=='('){++paren;continue;}
    if(ch==')'){if(paren>0)--paren;continue;}
    if(ch=='['){if(paren==0&&brack==0)++b;++brack;continue;}
    if(ch==']'){if(brack>0)--brack;continue;}
    if(paren||brack)continue;
    if(ch=='#')++a;
    else if(ch=='.')++b;
    else if(ch==':'){
      ++b;
      if(i+1<s.size()&&s[i+1]==':'){++c;++i;}
    }
  }
  std::vector<std::string> ps;std::vector<char> combs;split_selector(s,ps,combs);
  for(const auto&part:ps)if(!part.empty()&&(std::isalpha((unsigned char)part[0])||part[0]=='_'))++c;
  return{a,b,c};
}
double number(const std::string&s,double base){
  const std::string t=trim(s);
  if(t.empty())return base;
  try{
    std::size_t used=0;
    const double v=std::stod(t,&used);
    const std::string unit=lower(trim(t.substr(used)));
    if(unit.rfind("%",0)==0)return v*base/100.0;
    if(unit.rfind("rem",0)==0)return v*16.0;
    if(unit.rfind("em",0)==0)return v*base;
    if(unit.rfind("pt",0)==0)return v*96.0/72.0;
    if(unit.rfind("pc",0)==0)return v*16.0;
    if(unit.rfind("in",0)==0)return v*96.0;
    if(unit.rfind("cm",0)==0)return v*96.0/2.54;
    if(unit.rfind("mm",0)==0)return v*96.0/25.4;
    if(unit.rfind("q",0)==0)return v*96.0/101.6;
    return v;
  }catch(...){return base;}
}
std::uint32_t color_value(const std::string& text,std::uint32_t fallback){
  std::string v=lower(trim(text));
  if(v.empty())return fallback;
  if(v=="black")return 0x000000ffu;
  if(v=="white")return 0xffffffffu;
  if(v=="red")return 0xff0000ffu;
  if(v=="green")return 0x008000ffu;
  if(v=="blue")return 0x0000ffffu;
  if(v=="gray"||v=="grey")return 0x808080ffu;
  if(v=="yellow")return 0xffff00ffu;
  if(v=="cyan"||v=="aqua")return 0x00ffffffu;
  if(v=="magenta"||v=="fuchsia")return 0xff00ffffu;
  if(v=="transparent")return 0x00000000u;
  if(v=="currentcolor"||v=="inherit")return fallback;
  auto hexval=[](char c)->int{return c>='0'&&c<='9'?c-'0':c>='a'&&c<='f'?c-'a'+10:c>='A'&&c<='F'?c-'A'+10:-1;};
  if(v.size()>1&&v[0]=='#'){
    const std::string h=v.substr(1);
    if(h.size()==3||h.size()==4){
      int r=hexval(h[0]),g=hexval(h[1]),b=hexval(h[2]),a=h.size()==4?hexval(h[3]):15;
      if(r>=0&&g>=0&&b>=0&&a>=0)return (std::uint32_t(r*17)<<24)|(std::uint32_t(g*17)<<16)|(std::uint32_t(b*17)<<8)|std::uint32_t(a*17);
    }else if(h.size()==6||h.size()==8){
      std::uint32_t value=0;bool ok=true;
      for(char c:h){const int d=hexval(c);if(d<0){ok=false;break;}value=(value<<4)|std::uint32_t(d);}
      if(ok)return h.size()==6?(value<<8)|0xffu:value;
    }
  }
  if(v.rfind("rgb",0)==0){
    const auto open=v.find('('),close=v.find(')');
    if(open!=std::string::npos&&close!=std::string::npos&&close>open){
      std::vector<double> parts;
      std::string body=v.substr(open+1,close-open-1);
      std::size_t start=0;
      while(start<=body.size()){
        const auto comma=body.find(',',start);
        const std::string piece=trim(body.substr(start,comma==std::string::npos?std::string::npos:comma-start));
        if(!piece.empty()){
          try{parts.push_back(piece.find('%')!=std::string::npos?std::stod(piece)*2.55:std::stod(piece));}catch(...){return fallback;}
        }
        if(comma==std::string::npos)break;
        start=comma+1;
      }
      if(parts.size()>=3){
        auto clamp=[](double x){return std::uint32_t(std::clamp(x,0.0,255.0)+0.5);};
        const std::uint32_t a=parts.size()>=4?clamp(parts[3]*255.0):255u;
        return (clamp(parts[0])<<24)|(clamp(parts[1])<<16)|(clamp(parts[2])<<8)|a;
      }
    }
  }
  return fallback;
}

bool parse_dimension(const std::string& text,double font_size,double& value,bool& percent){
  const std::string t=trim(lower(text));
  if(t.empty()||t=="auto"||t=="none"||t=="normal")return false;
  percent=t.find('%')!=std::string::npos;
  value=percent?number(t,100.0):number(t,font_size);
  return true;
}

// Split a declaration value on top-level whitespace (parenthesised groups
// such as rgb(...) or calc(...) stay together).
std::vector<std::string> split_tokens(const std::string& v){
  std::vector<std::string> out;std::string cur;int depth=0;
  for(char ch:v){
    if(ch=='(')++depth;else if(ch==')'&&depth>0)--depth;
    if(depth==0&&(ch==' '||ch=='\t'||ch=='\r'||ch=='\n')){if(!cur.empty()){out.push_back(cur);cur.clear();}continue;}
    cur.push_back(ch);
  }
  if(!cur.empty())out.push_back(cur);
  return out;
}

// CSS 1-4 value box expansion: [top, right, bottom, left].
std::vector<std::string> expand4(const std::vector<std::string>& t){
  if(t.size()==1)return{t[0],t[0],t[0],t[0]};
  if(t.size()==2)return{t[0],t[1],t[0],t[1]};
  if(t.size()==3)return{t[0],t[1],t[2],t[1]};
  if(t.size()==4)return t;
  return {};
}

bool is_border_style_token(const std::string& t){
  return t=="none"||t=="hidden"||t=="dotted"||t=="dashed"||t=="solid"||t=="double"||
         t=="groove"||t=="ridge"||t=="inset"||t=="outset";
}
bool is_border_width_token(const std::string& t){
  if(t=="thin"||t=="medium"||t=="thick")return true;
  const unsigned char c=t.empty()?0:static_cast<unsigned char>(t[0]);
  return c>='0'&&c<='9'||c=='.'||c=='-'||c=='+';
}

// Parse a border shorthand value into width/style/color tokens, in any order.
void parse_border_shorthand(const std::string& v,std::string& width,std::string& style,std::string& color){
  width="medium";style="none";color="currentcolor";
  std::vector<std::string> rest;
  for(const auto& raw:split_tokens(v)){
    const std::string t=lower(trim(raw));
    if(is_border_style_token(t))style=t;
    else if(is_border_width_token(t))width=t;
    else rest.push_back(t);
  }
  if(!rest.empty()){
    color=rest[0];
    for(std::size_t i=1;i<rest.size();++i)color+=" "+rest[i];
  }
}

double border_width_value(const std::string& v,double font_size){
  const std::string t=lower(trim(v));
  if(t=="thin")return 1.0;
  if(t=="medium")return 3.0;
  if(t=="thick")return 5.0;
  return std::max(0.0,number(t,font_size));
}

void apply_decl(ComputedStyle&c,const std::string&k,const std::string&v,double parent){
  if(v=="inherit"||v=="initial"||v=="unset")return;
  if(k=="writing-mode"||k=="-epub-writing-mode"||k=="-webkit-writing-mode"){if(v=="vertical-rl")c.writing=WritingMode::vertical_rl;else if(v=="vertical-lr")c.writing=WritingMode::vertical_lr;else if(v=="horizontal-tb")c.writing=WritingMode::horizontal_tb;}
  else if(k=="font-size")c.font_size=number(v,parent);
  else if(k=="margin-top")c.margin_top=trim(lower(v))=="auto"?0.0:number(v,c.font_size);
  else if(k=="margin-right")c.margin_right=trim(lower(v))=="auto"?0.0:number(v,c.font_size);
  else if(k=="margin-bottom")c.margin_bottom=trim(lower(v))=="auto"?0.0:number(v,c.font_size);
  else if(k=="margin-left")c.margin_left=trim(lower(v))=="auto"?0.0:number(v,c.font_size);
  else if(k=="margin-inline-start"){const double x=trim(lower(v))=="auto"?0.0:number(v,c.font_size);if(c.writing==WritingMode::vertical_lr)c.margin_left=x;else if(c.writing==WritingMode::vertical_rl)c.margin_top=x;else if(c.direction)c.margin_right=x;else c.margin_left=x;}
  else if(k=="margin-inline-end"){const double x=trim(lower(v))=="auto"?0.0:number(v,c.font_size);if(c.writing==WritingMode::vertical_lr)c.margin_right=x;else if(c.writing==WritingMode::vertical_rl)c.margin_bottom=x;else if(c.direction)c.margin_left=x;else c.margin_right=x;}
  else if(k=="padding-top")c.padding_top=std::max(0.0,number(v,c.font_size));
  else if(k=="padding-right")c.padding_right=std::max(0.0,number(v,c.font_size));
  else if(k=="padding-bottom")c.padding_bottom=std::max(0.0,number(v,c.font_size));
  else if(k=="padding-left")c.padding_left=std::max(0.0,number(v,c.font_size));
  else if(k=="padding-inline-start"){const double x=std::max(0.0,number(v,c.font_size));if(c.writing==WritingMode::vertical_rl)c.padding_top=x;else if(c.direction&&c.writing==WritingMode::horizontal_tb)c.padding_right=x;else c.padding_left=x;}
  else if(k=="padding-inline-end"){const double x=std::max(0.0,number(v,c.font_size));if(c.writing==WritingMode::vertical_rl)c.padding_bottom=x;else if(c.direction&&c.writing==WritingMode::horizontal_tb)c.padding_left=x;else c.padding_right=x;}
  // Logical block properties (Chimahon's forced paragraph spacing uses
  // margin-block-end; publishers use the physical/logical mix freely).
  else if(k=="margin-block-start"){const double x=trim(lower(v))=="auto"?0.0:number(v,c.font_size);if(c.writing==WritingMode::vertical_rl)c.margin_right=x;else if(c.writing==WritingMode::vertical_lr)c.margin_left=x;else c.margin_top=x;}
  else if(k=="margin-block-end"){const double x=trim(lower(v))=="auto"?0.0:number(v,c.font_size);if(c.writing==WritingMode::vertical_rl)c.margin_left=x;else if(c.writing==WritingMode::vertical_lr)c.margin_right=x;else c.margin_bottom=x;}
  else if(k=="padding-block-start"){const double x=std::max(0.0,number(v,c.font_size));if(c.writing==WritingMode::vertical_rl)c.padding_right=x;else if(c.writing==WritingMode::vertical_lr)c.padding_left=x;else c.padding_top=x;}
  else if(k=="padding-block-end"){const double x=std::max(0.0,number(v,c.font_size));if(c.writing==WritingMode::vertical_rl)c.padding_left=x;else if(c.writing==WritingMode::vertical_lr)c.padding_right=x;else c.padding_bottom=x;}
  else if(k=="white-space"||k=="-epub-white-space"){
    const auto t=trim(lower(v));
    c.white_space=t=="pre"?1:t=="pre-wrap"?2:t=="nowrap"?3:t=="pre-line"?4:0;
  }
  else if(k=="line-height"){
    const auto t=trim(v);
    if(t=="normal")c.line_height=0;
    else{
      try{
        std::size_t used=0;const double n=std::stod(t,&used);
        c.line_height=(used==t.size()&&c.font_size>0)?n:number(t,c.font_size)/c.font_size;
      }catch(...){c.line_height=0;}
    }
  }
  else if(k=="text-indent")c.text_indent=number(v,c.font_size);
  else if(k=="ruby-overhang")c.ruby_overhang_spaces=(trim(lower(v))=="spaces");
  else if(k=="ruby-align"){const auto a=trim(lower(v));c.ruby_align=a=="start"?1:a=="end"?2:a=="space-between"?3:a=="space-around"?4:0;}
  else if(k=="width"||k=="height"||k=="max-width"||k=="max-height"){
    const auto t=lower(trim(v));
    if(t.find("max-content")!=std::string::npos)c.max_content=true;
    else{
      double value=0;bool percent=false;
      if(parse_dimension(t,c.font_size,value,percent)){
        if(k=="width"){c.width=value;c.width_percent=percent;}
        else if(k=="height"){c.height=value;c.height_percent=percent;}
        else if(k=="max-width"){c.max_width=value;c.max_width_percent=percent;}
        else{c.max_height=value;c.max_height_percent=percent;}
      }
    }
  }
  else if(k=="border-left-width")c.border_left=border_width_value(v,c.font_size);
  else if(k=="border-right-width")c.border_right=border_width_value(v,c.font_size);
  else if(k=="border-top-width")c.border_top=border_width_value(v,c.font_size);
  else if(k=="border-bottom-width")c.border_bottom=border_width_value(v,c.font_size);
  else if(k=="border-left-style")c.border_left_style=(trim(lower(v))=="none"||trim(lower(v))=="hidden")?0:1;
  else if(k=="border-right-style")c.border_right_style=(trim(lower(v))=="none"||trim(lower(v))=="hidden")?0:1;
  else if(k=="border-top-style")c.border_top_style=(trim(lower(v))=="none"||trim(lower(v))=="hidden")?0:1;
  else if(k=="border-bottom-style")c.border_bottom_style=(trim(lower(v))=="none"||trim(lower(v))=="hidden")?0:1;
  else if(k=="border-left-color"){c.border_left_color=color_value(v,c.color);c.border_left_color_current=trim(lower(v))=="currentcolor";}
  else if(k=="border-right-color"){c.border_right_color=color_value(v,c.color);c.border_right_color_current=trim(lower(v))=="currentcolor";}
  else if(k=="border-top-color"){c.border_top_color=color_value(v,c.color);c.border_top_color_current=trim(lower(v))=="currentcolor";}
  else if(k=="border-bottom-color"){c.border_bottom_color=color_value(v,c.color);c.border_bottom_color_current=trim(lower(v))=="currentcolor";}
  else if(k=="color")c.color=color_value(v,c.color);
  else if(k=="letter-spacing"){
    const auto t=trim(lower(v));
    c.letter_spacing=t=="normal"?0.0:number(t,c.font_size);
  }
  else if(k=="word-spacing"){
    const auto t=trim(lower(v));
    c.word_spacing=t=="normal"?0.0:number(t,c.font_size);
  }
  else if(k=="direction"){
    const auto t=trim(lower(v));
    if(t=="rtl")c.direction=1;else if(t=="ltr")c.direction=0;
  }
  else if(k=="text-align"){
    const auto t=trim(lower(v));
    // start/end resolve to physical left/right using the element direction,
    // which walk() applies before text-align.
    c.text_align=t=="center"?1:t=="justify"?3:
                 t=="right"?2:t=="left"?0:
                 t=="start"?(c.direction?2:0):
                 t=="end"?(c.direction?0:2):0;
  }
  else if(k=="text-decoration"||k=="text-decoration-line"){
    const auto t=trim(lower(v));
    c.text_decoration=0;
    if(t.find("underline")!=std::string::npos)c.text_decoration|=1;
    if(t.find("overline")!=std::string::npos)c.text_decoration|=2;
    if(t.find("line-through")!=std::string::npos)c.text_decoration|=4;
  }
  else if(k=="vertical-align"){
    const auto t=trim(lower(v));
    c.vertical_align=t=="super"?1:t=="sub"?2:t=="top"?3:t=="middle"?4:t=="text-bottom"?5:0;
  }
  else if(k=="text-emphasis-style"||k=="-webkit-text-emphasis-style"||k=="-epub-text-emphasis-style"){
    const auto t=trim(lower(v));
    c.emphasis_style=t.find("sesame")!=std::string::npos?3:
                     t.find("circle")!=std::string::npos?2:
                     t.find("dot")!=std::string::npos?1:0;
  }
  else if(k=="text-emphasis-color"||k=="-webkit-text-emphasis-color"||k=="-epub-text-emphasis-color"){
    c.emphasis_color=color_value(v,c.color);c.emphasis_color_set=true;
  }
  else if(k=="font-weight"){
    const auto w=trim(lower(v));
    if(w=="bold"||w=="bolder")c.font_weight=700;
    else if(w=="normal"||w=="lighter")c.font_weight=400;
    else{try{c.font_weight=std::stoi(w);}catch(...){}}
  }
  else if(k=="font-style")c.italic=(trim(lower(v))=="italic"||trim(lower(v))=="oblique");
  else if(k=="display"){
    const auto d=trim(lower(v));
    c.display=d!="none";
    c.display_mode=d=="none"?1:d=="block"?2:d=="inline"?3:d=="inline-block"?4:0;
  }
  else if(k=="break-before"||k=="break-after"||k=="page-break-before"||k=="page-break-after"){
    const auto d=trim(lower(v));
    int value=0;
    if(d=="page"||d=="always"||d=="all"||d=="left"||d=="right"||d=="recto"||d=="verso")value=2;
    else if(d=="column")value=3;
    else if(d=="avoid"||d=="avoid-page"||d=="avoid-column")value=1;
    if(k.find("after")!=std::string::npos)c.break_after=value;else c.break_before=value;
  }
  else if(k=="break-inside"||k=="page-break-inside"||k=="-webkit-column-break-inside"){
    const auto d=trim(lower(v));
    c.break_inside=(d=="avoid"||d=="avoid-page"||d=="avoid-column")?1:0;
  }
  else if(k=="orphans"||k=="widows"){
    try{const int n=std::max(1,std::stoi(trim(v)));if(k=="orphans")c.orphans=n;else c.widows=n;}catch(...){}
  }
  else if(k=="line-break"||k=="-epub-line-break"||k=="-webkit-line-break"){
    const auto d=trim(lower(v));
    if(d!="inherit")c.line_break=d=="strict"?1:d=="loose"?2:d=="anywhere"?3:0;
  }
  else if(k=="text-combine-upright"||k=="-epub-text-combine"||k=="-epub-text-combine-upright"||
          k=="-webkit-text-combine"||k=="-webkit-text-combine-upright"){
    const auto d=trim(lower(v));
    if(d!="inherit")c.text_combine_upright=d=="none"||d.empty()?0:1;
  }
  else if(k=="word-break"||k=="-epub-word-break"||k=="-webkit-word-break"){
    const auto d=trim(lower(v));
    if(d!="inherit")c.word_break=d=="break-all"?1:d=="keep-all"?2:0;
  }
  else if(k=="overflow-wrap"||k=="word-wrap"){
    const auto d=trim(lower(v));
    if(d!="inherit")c.overflow_wrap=(d=="break-word"||d=="anywhere")?1:0;
  }
  else if(k=="hyphens"||k=="-epub-hyphens"||k=="-webkit-hyphens"||k=="-moz-hyphens"){
    const auto d=trim(lower(v));
    if(d!="inherit")c.hyphens=d=="none"?1:d=="auto"?2:0;
  }
}
// First strong directional character in a subtree, for dir=auto:
// 1 = RTL script, 0 = LTR script, -1 = none found (weak characters only).
int first_strong_direction(const Node& n) {
  if (n.kind == Node::Kind::text) {
    const std::string& s = n.text;
    for (std::size_t i = 0; i < s.size();) {
      const unsigned char c0 = static_cast<unsigned char>(s[i]);
      std::uint32_t cp = c0;
      std::size_t len = 1;
      if ((c0 & 0xe0) == 0xc0 && i + 1 < s.size()) { cp = ((c0 & 0x1f) << 6) | (static_cast<unsigned char>(s[i + 1]) & 0x3f); len = 2; }
      else if ((c0 & 0xf0) == 0xe0 && i + 2 < s.size()) { cp = ((c0 & 0x0f) << 12) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 2]) & 0x3f); len = 3; }
      else if ((c0 & 0xf8) == 0xf0 && i + 3 < s.size()) { cp = ((c0 & 0x07) << 18) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 12) | ((static_cast<unsigned char>(s[i + 2]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 3]) & 0x3f); len = 4; }
      i += len;
      const bool rtl = (cp >= 0x0590 && cp <= 0x05ff) || (cp >= 0x0600 && cp <= 0x06ff) ||
                       (cp >= 0x0700 && cp <= 0x074f) || (cp >= 0x0750 && cp <= 0x077f) ||
                       (cp >= 0x0780 && cp <= 0x07bf) || (cp >= 0x08a0 && cp <= 0x08ff) ||
                       (cp >= 0xfb1d && cp <= 0xfdff) || (cp >= 0xfe70 && cp <= 0xfeff);
      if (rtl) return 1;
      const bool ltr = (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') ||
                       (cp >= 0x00c0 && cp <= 0x024f && cp != 0x00d7 && cp != 0x00f7) ||
                       (cp >= 0x0370 && cp <= 0x052f) || (cp >= 0x0530 && cp <= 0x058f) ||
                       (cp >= 0x0900 && cp <= 0x17ff) || (cp >= 0x1e00 && cp <= 0x1eff) ||
                       (cp >= 0x3040 && cp <= 0x30ff) || (cp >= 0x3400 && cp <= 0x9fff) ||
                       (cp >= 0xac00 && cp <= 0xd7ff) || (cp >= 0xf900 && cp <= 0xfaff);
      if (ltr) return 0;
    }
    return -1;
  }
  for (const auto& ch : n.children) {
    const int found = first_strong_direction(*ch);
    if (found >= 0) return found;
  }
  return -1;
}

void walk(Node& n, const std::vector<Rule>& rules, const RuleIndex& index, ComputedStyle parent) {
  ComputedStyle c;
  c.writing = parent.writing;
  c.font_size = parent.font_size;
  c.line_height = parent.line_height;
  c.text_indent = parent.text_indent;
  c.max_content = false;
  c.ruby_overhang_spaces = false;
  c.ruby_align = parent.ruby_align;
  c.color = parent.color;
  c.font_weight = parent.font_weight;
  c.italic = parent.italic;
  c.width = -1; c.height = -1; c.max_width = -1; c.max_height = -1;
  c.width_percent = false; c.height_percent = false;
  c.max_width_percent = false; c.max_height_percent = false;
  c.letter_spacing = parent.letter_spacing;
  c.word_spacing = parent.word_spacing;
  c.text_align = parent.text_align;
  c.text_combine_upright = parent.text_combine_upright;
  c.word_break = parent.word_break;
  c.overflow_wrap = parent.overflow_wrap;
  c.hyphens = parent.hyphens;
  c.white_space = parent.white_space;
  c.text_decoration = parent.text_decoration;
  c.vertical_align = 0;
  c.emphasis_style = parent.emphasis_style;
  c.emphasis_color = parent.emphasis_color_set ? parent.emphasis_color : parent.color;
  c.emphasis_color_set = parent.emphasis_color_set;
  c.border_left_color = parent.border_left_color;
  c.border_right_color = parent.border_right_color;
  c.border_top_color = parent.border_top_color;
  c.border_bottom_color = parent.border_bottom_color;
  c.display_mode = 0;
  c.display = true;
  c.orphans = parent.orphans;
  c.widows = parent.widows;
  c.direction = parent.direction;
  {
    const std::string dir_attr = lower(trim(n.attr("dir")));
    if (dir_attr == "rtl") c.direction = 1;
    else if (dir_attr == "ltr") c.direction = 0;
    else if (dir_attr == "auto") {
      const int strong = first_strong_direction(n);
      if (strong >= 0) c.direction = strong;
    }
  }

  // Minimal UA defaults, applied before author rules so any author
  // declaration wins. Deliberately no UA block margins: this engine already
  // separates blocks by a line gap, and EPUB stylesheets normally reset them.
  if (n.tag == "b" || n.tag == "strong") c.font_weight = 700;
  if (n.tag == "i" || n.tag == "em" || n.tag == "cite" || n.tag == "dfn" || n.tag == "var") c.italic = true;
  if (n.tag == "h1") { c.font_size = parent.font_size * 2.0; c.font_weight = 700; }
  if (n.tag == "h2") { c.font_size = parent.font_size * 1.5; c.font_weight = 700; }
  if (n.tag == "h3") { c.font_size = parent.font_size * 1.17; c.font_weight = 700; }
  if (n.tag == "h4") { c.font_weight = 700; }
  if (n.tag == "h5") { c.font_size = parent.font_size * 0.83; c.font_weight = 700; }
  if (n.tag == "h6") { c.font_size = parent.font_size * 0.67; c.font_weight = 700; }
  if (n.tag == "small") c.font_size = parent.font_size * 0.83;
  if (n.tag == "sub") { c.vertical_align = 2; c.font_size = parent.font_size * 0.83; }
  if (n.tag == "sup") { c.vertical_align = 1; c.font_size = parent.font_size * 0.83; }
  if (n.tag == "pre") c.white_space = 1;
  if (n.tag == "s" || n.tag == "strike" || n.tag == "del") c.text_decoration |= 4;
  if (n.tag == "u" || n.tag == "ins") c.text_decoration |= 1;

  // Cascade: pick a winner per longhand. Shorthands expand here so that
  // `margin:0; margin-top:5px` in any order follows source order instead of
  // whichever key an unordered map happens to visit last.
  using ChosenMap = std::unordered_map<std::string, std::tuple<bool,int,int,int,int,Decl>>;
  ChosenMap chosen;
  int seq = 0;
  auto put = [&](const std::string& key, const std::string& value, bool important,
                 int a, int b, int cc) {
    auto rank = std::tuple{important, a, b, cc, seq};
    auto it = chosen.find(key);
    if (it == chosen.end() ||
        std::tuple{std::get<0>(it->second), std::get<1>(it->second), std::get<2>(it->second),
                   std::get<3>(it->second), std::get<4>(it->second)} < rank) {
      chosen[key] = {important, a, b, cc, seq, Decl{value, important}};
    }
  };
  auto put_decl = [&](const std::string& key0, const std::string& value, bool important,
                      int a, int b, int cc) {
    const std::string key = lower(key0);
    static const char* sides[] = {"top", "right", "bottom", "left"};
    if (key == "margin" || key == "padding") {
      const auto vals = expand4(split_tokens(value));
      for (int i = 0; i < 4 && i < int(vals.size()); ++i)
        put(key + "-" + sides[i], vals[size_t(i)], important, a, b, cc);
      return;
    }
    if (key == "border-width" || key == "border-style" || key == "border-color") {
      const auto vals = expand4(split_tokens(value));
      const std::string prop = key.substr(7);
      for (int i = 0; i < 4 && i < int(vals.size()); ++i)
        put(std::string("border-") + sides[i] + "-" + prop, vals[size_t(i)], important, a, b, cc);
      return;
    }
    if (key == "border" || key == "border-top" || key == "border-right" ||
        key == "border-bottom" || key == "border-left") {
      std::string w, st, col;
      parse_border_shorthand(value, w, st, col);
      const int count = key == "border" ? 4 : 1;
      for (int i = 0; i < count; ++i) {
        const std::string side = count == 4 ? sides[i] : key.substr(7);
        put("border-" + side + "-width", w, important, a, b, cc);
        put("border-" + side + "-style", st, important, a, b, cc);
        put("border-" + side + "-color", col, important, a, b, cc);
      }
      return;
    }
    put(key, value, important, a, b, cc);
  };
  {
    std::vector<std::size_t> candidates=index.universal;
    auto add_bucket=[&](const std::unordered_map<std::string,std::vector<std::size_t>>& m,
                        const std::string& key){
      const auto it=m.find(key);
      if(it!=m.end())candidates.insert(candidates.end(),it->second.begin(),it->second.end());
    };
    add_bucket(index.by_tag,n.tag);
    const std::string_view id_value=n.attr_view("id");
    if(!id_value.empty())add_bucket(index.by_id,std::string(id_value));
    {
      const std::string_view cls=n.attr_view("class");
      std::size_t i=0;
      while(i<cls.size()){
        while(i<cls.size()&&(cls[i]==' '||cls[i]=='\t'||cls[i]=='\r'||cls[i]=='\n'))++i;
        std::size_t j=i;
        while(j<cls.size()&&cls[j]!=' '&&cls[j]!='\t'&&cls[j]!='\r'&&cls[j]!='\n')++j;
        if(j>i)add_bucket(index.by_class,std::string(cls.substr(i,j-i)));
        i=j;
      }
    }
    std::sort(candidates.begin(),candidates.end());
    for(const std::size_t ri:candidates){
      const auto& r=rules[ri];
      if(!matches_parts(n, r.parts, r.combs)) continue;
      for (const auto& [k, d] : r.declarations) {
        ++seq;
        put_decl(k, d.value, d.important, r.ids, r.classes, r.tags);
      }
    }
  }
  {
    std::istringstream is(n.attr("style"));
    std::string d;
    while (std::getline(is, d, ';')) {
      auto colon = d.find(':');
      if (colon == d.npos) continue;
      auto k = lower(trim(d.substr(0, colon)));
      auto v = trim(d.substr(colon + 1));
      bool imp = false;
      auto bang = v.find("!important");
      if (bang != v.npos) { imp = true; v = trim(v.substr(0, bang)); }
      ++seq;
      put_decl(k, v, imp, 1, 0, 0);
    }
  }

  if (auto it = chosen.find("font-size"); it != chosen.end())
    apply_decl(c, "font-size", std::get<5>(it->second).value, parent.font_size);
  if (auto it = chosen.find("writing-mode"); it != chosen.end())
    apply_decl(c, "writing-mode", std::get<5>(it->second).value, parent.font_size);
  if (auto it = chosen.find("direction"); it != chosen.end())
    apply_decl(c, "direction", std::get<5>(it->second).value, parent.font_size);
  for (auto& [k, r] : chosen) {
    if (k == "font-size" || k == "writing-mode" || k == "direction") continue;
    apply_decl(c, k, std::get<5>(r).value, parent.font_size);
  }

  // currentcolor resolves against the element's final text colour, and a
  // border with no visible style has a used width of zero.
  if (c.border_left_color_current) c.border_left_color = c.color;
  if (c.border_right_color_current) c.border_right_color = c.color;
  if (c.border_top_color_current) c.border_top_color = c.color;
  if (c.border_bottom_color_current) c.border_bottom_color = c.color;
  if (c.border_left_style == 0) c.border_left = 0;
  if (c.border_right_style == 0) c.border_right = 0;
  if (c.border_top_style == 0) c.border_top = 0;
  if (c.border_bottom_style == 0) c.border_bottom = 0;

  n.attrs["data-native-writing-mode"] = c.writing == WritingMode::vertical_rl ? "vertical-rl" : c.writing == WritingMode::vertical_lr ? "vertical-lr" : "horizontal-tb";
  n.attrs["data-native-direction"] = std::to_string(c.direction);
  n.attrs["data-native-font-size"] = std::to_string(c.font_size);
  n.attrs["data-native-margin-top"] = std::to_string(c.margin_top);
  n.attrs["data-native-margin-right"] = std::to_string(c.margin_right);
  n.attrs["data-native-margin-bottom"] = std::to_string(c.margin_bottom);
  n.attrs["data-native-margin-left"] = std::to_string(c.margin_left);
  n.attrs["data-native-padding-top"] = std::to_string(c.padding_top);
  n.attrs["data-native-padding-right"] = std::to_string(c.padding_right);
  n.attrs["data-native-padding-bottom"] = std::to_string(c.padding_bottom);
  n.attrs["data-native-padding-left"] = std::to_string(c.padding_left);
  n.attrs["data-native-line-height"] = std::to_string(c.line_height);
  n.attrs["data-native-text-indent"] = std::to_string(c.text_indent);
  n.attrs["data-native-border-left"] = std::to_string(c.border_left);
  n.attrs["data-native-border-right"] = std::to_string(c.border_right);
  n.attrs["data-native-border-top"] = std::to_string(c.border_top);
  n.attrs["data-native-border-bottom"] = std::to_string(c.border_bottom);
  n.attrs["data-native-border-left-style"] = std::to_string(c.border_left_style);
  n.attrs["data-native-border-right-style"] = std::to_string(c.border_right_style);
  n.attrs["data-native-border-top-style"] = std::to_string(c.border_top_style);
  n.attrs["data-native-border-bottom-style"] = std::to_string(c.border_bottom_style);
  n.attrs["data-native-border-left-color"] = std::to_string(c.border_left_color);
  n.attrs["data-native-border-right-color"] = std::to_string(c.border_right_color);
  n.attrs["data-native-border-top-color"] = std::to_string(c.border_top_color);
  n.attrs["data-native-border-bottom-color"] = std::to_string(c.border_bottom_color);
  n.attrs["data-native-white-space"] = std::to_string(c.white_space);
  n.attrs["data-native-max-content"] = c.max_content ? "yes" : "no";
  n.attrs["data-native-ruby-overhang"] = c.ruby_overhang_spaces ? "spaces" : "auto";
  n.attrs["data-native-ruby-align"] = std::to_string(c.ruby_align);
  n.attrs["data-native-color"] = std::to_string(c.color);
  n.attrs["data-native-font-weight"] = std::to_string(c.font_weight);
  n.attrs["data-native-italic"] = c.italic ? "yes" : "no";
  n.attrs["data-native-width"] = std::to_string(c.width);
  n.attrs["data-native-height"] = std::to_string(c.height);
  n.attrs["data-native-width-percent"] = c.width_percent ? "yes" : "no";
  n.attrs["data-native-height-percent"] = c.height_percent ? "yes" : "no";
  n.attrs["data-native-max-width"] = std::to_string(c.max_width);
  n.attrs["data-native-max-height"] = std::to_string(c.max_height);
  n.attrs["data-native-max-width-percent"] = c.max_width_percent ? "yes" : "no";
  n.attrs["data-native-max-height-percent"] = c.max_height_percent ? "yes" : "no";
  n.attrs["data-native-display-mode"] = std::to_string(c.display_mode);
  n.attrs["data-native-letter-spacing"] = std::to_string(c.letter_spacing);
  n.attrs["data-native-word-spacing"] = std::to_string(c.word_spacing);
  n.attrs["data-native-text-align"] = std::to_string(c.text_align);
  n.attrs["data-native-text-decoration"] = std::to_string(c.text_decoration);
  n.attrs["data-native-vertical-align"] = std::to_string(c.vertical_align);
  n.attrs["data-native-emphasis-style"] = std::to_string(c.emphasis_style);
  n.attrs["data-native-emphasis-color"] = std::to_string(c.emphasis_color);
  n.attrs["data-native-emphasis-color-set"] = c.emphasis_color_set ? "yes" : "no";
  n.attrs["data-native-display"] = c.display ? "yes" : "no";
  n.attrs["data-native-break-before"] = std::to_string(c.break_before);
  n.attrs["data-native-break-after"] = std::to_string(c.break_after);
  n.attrs["data-native-break-inside"] = std::to_string(c.break_inside);
  n.attrs["data-native-orphans"] = std::to_string(c.orphans);
  n.attrs["data-native-widows"] = std::to_string(c.widows);
  n.attrs["data-native-line-break"] = std::to_string(c.line_break);
  n.attrs["data-native-combine-upright"] = std::to_string(c.text_combine_upright);
  n.attrs["data-native-word-break"] = std::to_string(c.word_break);
  n.attrs["data-native-overflow-wrap"] = std::to_string(c.overflow_wrap);
  n.attrs["data-native-hyphens"] = std::to_string(c.hyphens);
  for (auto& ch : n.children) walk(*ch, rules, index, c);
}
} // namespace
namespace {
ComputedStyle compute_style_of(const Node& n) {
  ComputedStyle c;
  auto w = n.attr("data-native-writing-mode");
  if (w == "vertical-rl") c.writing = WritingMode::vertical_rl;
  else if (w == "vertical-lr") c.writing = WritingMode::vertical_lr;
  // Serialised values are plain numbers from std::to_string; parse them with
  // strtod/strtol instead of trim+stod (this runs per node per layout).
  auto num = [&](const char* key, double fallback) {
    const std::string v = n.attr(key);
    const char* s = v.c_str();
    while (*s == ' ' || *s == '\t') ++s;
    return *s ? std::strtod(s, nullptr) : fallback;
  };
  auto integer = [&](const char* key, const char* fallback) {
    const std::string v = n.attr(key);
    const char* s = v.empty() ? fallback : v.c_str();
    return int(std::strtol(s, nullptr, 10));
  };
  auto colour = [&](const char* key) {
    const std::string v = n.attr(key);
    const char* s = v.empty() ? "0" : v.c_str();
    return std::uint32_t(std::strtoul(s, nullptr, 10));
  };
  c.font_size = num("data-native-font-size", 16);
  c.margin_top = num("data-native-margin-top", 0);
  c.margin_right = num("data-native-margin-right", 0);
  c.margin_bottom = num("data-native-margin-bottom", 0);
  c.margin_left = num("data-native-margin-left", 0);
  c.padding_top = num("data-native-padding-top", 0);
  c.padding_right = num("data-native-padding-right", 0);
  c.padding_bottom = num("data-native-padding-bottom", 0);
  c.padding_left = num("data-native-padding-left", 0);
  c.line_height = num("data-native-line-height", 0);
  c.text_indent = num("data-native-text-indent", 0);
  c.border_left = num("data-native-border-left", 0);
  c.border_right = num("data-native-border-right", 0);
  c.border_top = num("data-native-border-top", 0);
  c.border_bottom = num("data-native-border-bottom", 0);
  c.border_left_style = integer("data-native-border-left-style", "0");
  c.border_right_style = integer("data-native-border-right-style", "0");
  c.border_top_style = integer("data-native-border-top-style", "0");
  c.border_bottom_style = integer("data-native-border-bottom-style", "0");
  c.border_left_color = colour("data-native-border-left-color");
  c.border_right_color = colour("data-native-border-right-color");
  c.border_top_color = colour("data-native-border-top-color");
  c.border_bottom_color = colour("data-native-border-bottom-color");
  c.white_space = integer("data-native-white-space", "0");
  c.max_content = n.attr("data-native-max-content") == "yes";
  c.ruby_overhang_spaces = n.attr("data-native-ruby-overhang") == "spaces";
  c.ruby_align = integer("data-native-ruby-align", "0");
  c.color = colour("data-native-color");
  c.font_weight = integer("data-native-font-weight", "400");
  c.italic = n.attr("data-native-italic") == "yes";
  c.width = num("data-native-width", -1);
  c.height = num("data-native-height", -1);
  c.width_percent = n.attr("data-native-width-percent") == "yes";
  c.height_percent = n.attr("data-native-height-percent") == "yes";
  c.max_width = num("data-native-max-width", -1);
  c.max_height = num("data-native-max-height", -1);
  c.max_width_percent = n.attr("data-native-max-width-percent") == "yes";
  c.max_height_percent = n.attr("data-native-max-height-percent") == "yes";
  c.display_mode = integer("data-native-display-mode", "0");
  c.letter_spacing = num("data-native-letter-spacing", 0);
  c.word_spacing = num("data-native-word-spacing", 0);
  c.text_align = integer("data-native-text-align", "0");
  c.text_decoration = integer("data-native-text-decoration", "0");
  c.vertical_align = integer("data-native-vertical-align", "0");
  c.emphasis_style = integer("data-native-emphasis-style", "0");
  c.emphasis_color = colour("data-native-emphasis-color");
  c.emphasis_color_set = n.attr("data-native-emphasis-color-set") == "yes";
  c.display = n.attr("data-native-display") != "no";
  c.break_before = integer("data-native-break-before", "0");
  c.break_after = integer("data-native-break-after", "0");
  c.break_inside = integer("data-native-break-inside", "0");
  c.orphans = integer("data-native-orphans", "2");
  c.widows = integer("data-native-widows", "2");
  c.line_break = integer("data-native-line-break", "0");
  c.text_combine_upright = integer("data-native-combine-upright", "0");
  c.word_break = integer("data-native-word-break", "0");
  c.overflow_wrap = integer("data-native-overflow-wrap", "0");
  c.hyphens = integer("data-native-hyphens", "0");
  c.direction = integer("data-native-direction", "0");
  return c;
}
thread_local std::unordered_map<const Node*, ComputedStyle> style_cache;
} // namespace
void clear_style_cache() { style_cache.clear(); }
ComputedStyle style_of(const Node& n) {
  const auto it = style_cache.find(&n);
  if (it != style_cache.end()) return it->second;
  ComputedStyle c = compute_style_of(n);
  style_cache.emplace(&n, c);
  return c;
}
Stylesheet apply_css(Node&root,const std::vector<std::string>&sheets){clear_style_cache();Stylesheet out;std::vector<Rule>rules;int order=0;
 for(const auto&raw:sheets){std::string css;for(std::size_t i=0;i<raw.size();){if(i+1<raw.size()&&raw[i]=='/'&&raw[i+1]=='*'){auto e=raw.find("*/",i+2);if(e==raw.npos){out.diagnostics.push_back("unterminated CSS comment");break;}css.append(raw.substr(i+2,e-i-2).size(),' ');i=e+2;}else css.push_back(raw[i++]);}std::size_t pos=0;
  while(pos<css.size()){while(pos<css.size()&&std::isspace((unsigned char)css[pos]))++pos;if(pos==css.size())break;if(css[pos]=='@'){auto semi=css.find(';',pos),brace=css.find('{',pos);if(semi!=css.npos&&(brace==css.npos||semi<brace)){std::string at=trim(css.substr(pos,semi-pos));if(at.rfind("@import",0)!=0&&at.rfind("@charset",0)!=0)out.diagnostics.push_back("unsupported CSS at-rule: "+at);pos=semi+1;continue;}if(brace!=css.npos){auto close=css.find('}',brace);if(close==css.npos){out.diagnostics.push_back("unterminated CSS at-rule");break;}out.diagnostics.push_back("unsupported CSS at-rule: "+trim(css.substr(pos,brace-pos)));pos=close+1;continue;}break;}
   auto brace=css.find('{',pos);if(brace==css.npos)break;auto close=css.find('}',brace+1);if(close==css.npos){out.diagnostics.push_back("unterminated CSS rule");break;}auto pre=trim(css.substr(pos,brace-pos));std::vector<std::pair<std::string,Decl>>decl;std::istringstream ds(css.substr(brace+1,close-brace-1));std::string part;while(std::getline(ds,part,';')){auto colon=part.find(':');if(colon==part.npos)continue;auto k=lower(trim(part.substr(0,colon))),v=trim(part.substr(colon+1));bool important=false;auto bang=v.find("!important");if(bang!=v.npos){important=true;v=trim(v.substr(0,bang));}if(k!="writing-mode"&&k!="-epub-writing-mode"&&k!="-webkit-writing-mode"&&k!="font-size"&&k!="line-height"&&k!="text-indent"&&k!="margin"&&k!="margin-top"&&k!="margin-bottom"&&k!="margin-left"&&k!="margin-right"&&k!="display"&&k!="ruby-overhang"&&k!="ruby-align"&&k!="width"&&k!="height"&&k!="max-width"&&k!="max-height"&&k!="border"&&k!="border-left"&&k!="border-right"&&k!="border-top"&&k!="border-bottom"&&k!="border-color"&&k!="border-style"&&k!="overflow"&&k!="white-space"&&k!="tab-size"&&k!="text-spacing-trim"&&k!="color"&&k!="font-weight"&&k!="font-style"&&k!="letter-spacing"&&k!="word-spacing"&&k!="text-align"&&k!="text-decoration"&&k!="text-decoration-line"&&k!="vertical-align"&&k!="text-emphasis-style"&&k!="text-emphasis-color"&&k!="-webkit-text-emphasis-style"&&k!="-webkit-text-emphasis-color"&&k!="-epub-text-emphasis-style"&&k!="-epub-text-emphasis-color"&&k!="break-before"&&k!="break-after"&&k!="break-inside"&&k!="page-break-before"&&k!="page-break-after"&&k!="page-break-inside"&&k!="-webkit-column-break-inside"&&k!="orphans"&&k!="widows"&&k!="line-break"&&k!="-epub-line-break"&&k!="-webkit-line-break"&&k!="text-combine-upright"&&k!="-epub-text-combine"&&k!="-epub-text-combine-upright"&&k!="-webkit-text-combine"&&k!="-webkit-text-combine-upright"&&k!="word-break"&&k!="-epub-word-break"&&k!="-webkit-word-break"&&k!="overflow-wrap"&&k!="word-wrap"&&k!="hyphens"&&k!="-epub-hyphens"&&k!="-webkit-hyphens"&&k!="-moz-hyphens"&&k!="direction"&&k.rfind("padding",0)!=0&&k.rfind("border-",0)!=0&&k.rfind("margin-",0)!=0)out.diagnostics.push_back("unsupported CSS property: "+k);decl.push_back({k,{v,important}});}
   std::istringstream ss(pre);std::string sel;while(std::getline(ss,sel,',')){sel=trim(sel);if(!supported(sel))out.diagnostics.push_back("unsupported selector: "+sel);else if(!sel.empty()){auto [a,b,c]=specificity(sel);rules.push_back({sel,decl,a,b,c,order++});split_selector(sel,rules.back().parts,rules.back().combs);}}pos=close+1;
  }
 }
 {const RuleIndex index=build_rule_index(rules);walk(root,rules,index,ComputedStyle{});}return out;}

std::vector<FontFaceSource> parse_font_faces(const std::string& css) {
  std::vector<FontFaceSource> out;
  std::size_t pos = 0;
  while ((pos = css.find("@font-face", pos)) != std::string::npos) {
    const auto brace = css.find('{', pos);
    if (brace == std::string::npos) break;
    const auto close = css.find('}', brace + 1);
    if (close == std::string::npos) break;
    const auto body = css.substr(brace + 1, close - brace - 1);
    pos = close + 1;
    std::string family, source;
    std::istringstream ds(body);
    std::string part;
    while (std::getline(ds, part, ';')) {
      const auto colon = part.find(':');
      if (colon == std::string::npos) continue;
      const auto key = lower(trim(part.substr(0, colon)));
      const auto value = trim(part.substr(colon + 1));
      if (key == "font-family") {
        family = lower(trim(value));
        if (family.size() >= 2 && (family.front() == '"' || family.front() == '\''))
          family = trim(family.substr(1, family.size() - 2));
      } else if (key == "src") {
        // Prefer a plain font file. FreeType cannot open WOFF containers, and
        // data: URIs would need their own decode step.
        const auto lowered = lower(value);
        std::size_t at = 0;
        while ((at = lowered.find("url(", at)) != std::string::npos) {
          const auto open = value.find('(', at);
          const auto end = value.find(')', open == std::string::npos ? at : open + 1);
          if (open == std::string::npos || end == std::string::npos) break;
          std::string url = trim(value.substr(open + 1, end - open - 1));
          if (url.size() >= 2 && (url.front() == '"' || url.front() == '\''))
            url = url.substr(1, url.size() - 2);
          const auto lower_url = lower(url);
          if (!url.empty() && lower_url.rfind("data:", 0) != 0 &&
              lower_url.find(".woff") == std::string::npos) {
            source = url;
            break;
          }
          at = end + 1;
        }
      }
    }
    if (!family.empty() && !source.empty()) out.push_back({family, source});
  }
  return out;
}
}
