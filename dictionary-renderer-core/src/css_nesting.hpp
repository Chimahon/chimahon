#pragma once
#include <lexbor/css/css.h>
#include <lexbor/css/syntax/tokenizer.h>
#include <memory>
#include <stdexcept>
#include <string>
#include <string_view>

namespace dictionary_core {
inline lxb_status_t css_append(const lxb_char_t* data,size_t size,void* output) {
    try { static_cast<std::string*>(output)->append(reinterpret_cast<const char*>(data),size);return LXB_STATUS_OK; }
    catch(...) { return LXB_STATUS_ERROR_MEMORY_ALLOCATION; }
}
inline void css_require(lxb_status_t status) {
    if(status!=LXB_STATUS_OK)throw std::runtime_error("CSS nesting normalization failed");
}
// Lexbor rejects generated pseudo-elements. Keep their position in the selector
// AST as an internal marker; the compiler matches the originating element.
inline std::string generated_selector(const std::string& selector) {
    auto* raw=lxb_css_syntax_tokenizer_create();if(!raw)throw std::bad_alloc();
    std::unique_ptr<lxb_css_syntax_tokenizer_t,decltype(&lxb_css_syntax_tokenizer_destroy)> tokens(raw,lxb_css_syntax_tokenizer_destroy);
    css_require(lxb_css_syntax_tokenizer_init(raw));
    lxb_css_syntax_tokenizer_buffer_set(raw,reinterpret_cast<const lxb_char_t*>(selector.data()),selector.size());
    std::string result;unsigned colons=0;
    for(;;) {
        auto* token=lxb_css_syntax_token(raw);if(!token)throw std::runtime_error("Generated selector tokenization failed");
        if(token->type==LXB_CSS_SYNTAX_TOKEN_COLON)++colons;
        else {
            const std::string_view name=token->type==LXB_CSS_SYNTAX_TOKEN_IDENT?
                std::string_view(reinterpret_cast<const char*>(token->types.ident.data),token->types.ident.length):std::string_view{};
            if((colons==1 || colons==2) && (name=="before" || name=="after" || name=="marker"))result+="[data-dc-generated-"+std::string(name)+"]";
            else {
                result.append(colons,':');
                if(token->type!=LXB_CSS_SYNTAX_TOKEN__EOF)css_require(lxb_css_syntax_token_serialize(token,css_append,&result));
            }
            colons=0;
        }
        if(token->type==LXB_CSS_SYNTAX_TOKEN__EOF)break;
        lxb_css_syntax_token_consume(raw);
    }
    return result;
}
// Token boundaries distinguish the nesting selector from '&' inside a string or escaped identifier.
inline std::string nested_selector(const std::string& selector,const std::string& parent) {
    if(parent.empty())return selector;
    auto* raw=lxb_css_syntax_tokenizer_create();
    if(!raw)throw std::bad_alloc();
    std::unique_ptr<lxb_css_syntax_tokenizer_t,decltype(&lxb_css_syntax_tokenizer_destroy)> tokenizer(raw,lxb_css_syntax_tokenizer_destroy);
    css_require(lxb_css_syntax_tokenizer_init(raw));
    lxb_css_syntax_tokenizer_buffer_set(raw,reinterpret_cast<const lxb_char_t*>(selector.data()),selector.size());
    std::string output,branch;bool explicit_parent=false;unsigned depth=0;
    auto commit=[&]() {
        if(!output.empty())output+=", ";
        if(!explicit_parent)output+=":is("+parent+") ";
        output+=branch;branch.clear();explicit_parent=false;
    };
    for(;;) {
        auto* token=lxb_css_syntax_token(raw);
        if(!token)throw std::runtime_error("CSS nesting tokenization failed");
        if(token->type==LXB_CSS_SYNTAX_TOKEN__EOF)break;
        if(token->type==LXB_CSS_SYNTAX_TOKEN_COMMA && depth==0)commit();
        else {
            if(token->type==LXB_CSS_SYNTAX_TOKEN_DELIM && token->types.delim.character=='&') {
                branch+=":is("+parent+")";explicit_parent=true;
            } else css_require(lxb_css_syntax_token_serialize(token,css_append,&branch));
            if(token->type==LXB_CSS_SYNTAX_TOKEN_FUNCTION || token->type==LXB_CSS_SYNTAX_TOKEN_L_PARENTHESIS ||
                token->type==LXB_CSS_SYNTAX_TOKEN_LS_BRACKET)++depth;
            if((token->type==LXB_CSS_SYNTAX_TOKEN_R_PARENTHESIS || token->type==LXB_CSS_SYNTAX_TOKEN_RS_BRACKET) && depth)--depth;
        }
        lxb_css_syntax_token_consume(raw);
    }
    commit();return output;
}
inline bool has_nested_rules(lxb_css_rule_list_t* list) {
    for(auto* rule=list->first;rule;rule=rule->next)
        if((rule->type==LXB_CSS_RULE_STYLE && lxb_css_rule_style(rule)->child) ||
            rule->type==LXB_CSS_RULE_BAD_STYLE ||
            (rule->type==LXB_CSS_RULE_AT_RULE && lxb_css_rule_at(rule)->type==LXB_CSS_AT_RULE_MEDIA))return true;
    return false;
}
inline void flatten_css(lxb_css_rule_list_t* list,const std::string& parent,std::string& output,std::string_view source,unsigned depth=0) {
    if(depth>128)throw std::length_error("CSS nesting limit");
    for(auto* rule=list->first;rule;rule=rule->next) {
        std::string selector;lxb_css_rule_declaration_list_t* declarations=nullptr;lxb_css_rule_list_t* child=nullptr;
        if(rule->type==LXB_CSS_RULE_STYLE) {
            auto* style=lxb_css_rule_style(rule);
            // Serializing :nth-of-type(1) via Lexbor yields invalid "0n1".
            // Retain the original selector tokens for the second parse.
            selector.assign(source.substr(style->prelude_begin, style->prelude_end - style->prelude_begin));
            declarations=style->declarations;child=style->child;
        } else if(rule->type==LXB_CSS_RULE_BAD_STYLE) {
            auto* style=lxb_css_rule_bad_style(rule);
            selector.assign(reinterpret_cast<const char*>(style->selectors.data),style->selectors.length);
            declarations=style->declarations;child=style->child;
        } else if (rule->type == LXB_CSS_RULE_AT_RULE && lxb_css_rule_at(rule)->type == LXB_CSS_AT_RULE_MEDIA) {
            // Lexbor's media serializer is a stub. Preserve the condition and
            // the position of the rules in the flattened cascade.
            const auto* media = lxb_css_rule_at(rule);
            if (media->u.media->block) {
                output += "@media ";
                output += source.substr(media->prelude_begin, media->prelude_end - media->prelude_begin);
                output += "{";
                flatten_css(media->u.media->block, parent, output, source, depth+1);
                output += "}\n";
            }
            continue;
        } else {
            css_require(lxb_css_rule_serialize(rule,css_append,&output));output+='\n';continue;
        }
        const auto resolved=generated_selector(nested_selector(selector,parent));
        if(declarations && declarations->first) {
            output+=resolved+"{";
            for(auto* item=declarations->first;item;item=item->next) {
                css_require(lxb_css_rule_serialize(item,css_append,&output));
                if(item->type==LXB_CSS_RULE_DECLARATION) {
                    auto* decl=lxb_css_rule_declaration(item);
                    // Lexbor's rule serializer omits !important for LXB_CSS_PROPERTY__UNDEF
                    // (which includes var(), color-mix(), calc(), etc.); preserve it here.
                    if(decl->important && decl->type==LXB_CSS_PROPERTY__UNDEF) output+=" !important";
                }
                output+=';';
            }
            output+="}\n";
        }
        if(child)flatten_css(child,resolved,output,source,depth+1);
    }
}
}
