// SPDX-License-Identifier: GPL-3.0-only
#pragma once

#include "session.h"
#include "broker.h"
#include <WeaselIPC.h>
#include <WeaselUI.h>
#include <boost/archive/text_woarchive.hpp>
#include <functional>
#include <map>
#include <sstream>

// Experimental Weasel server backend. The Windows frontend uses its existing
// TSF protocol; conversion, dictionary matching and ranking stay in our broker.
class KoreanRomanHandler final : public weasel::RequestHandler {
public:
    explicit KoreanRomanHandler(weasel::UI* ui) : ui_(ui) {
        auto& st = ui_->style();
        st.font_face = st.label_font_face = st.comment_font_face = L"Segoe UI";
        st.font_point = 18; st.label_font_point = 14; st.comment_font_point = 12;
        st.inline_preedit = true;
        st.back_color = 0xfff7f7f7; st.border_color = 0xffd9d9d9;
        st.text_color = st.candidate_text_color = st.label_text_color = 0xff222222;
        st.hilited_back_color = st.hilited_candidate_back_color = 0xffa75916;
        st.hilited_text_color = st.hilited_candidate_text_color = st.hilited_label_text_color = 0xffffffff;
        st.border = 1; st.margin_x = 8; st.margin_y = 8; st.spacing = 3;
        st.candidate_spacing = 3; st.hilite_spacing = 5; st.hilite_padding_x = 5;
        st.hilite_padding_y = 3; st.round_corner = st.round_corner_ex = 5;
        st.layout_type = weasel::UIStyle::LAYOUT_VERTICAL;
    }
    void Initialize() override {
        // Start the existing per-user engine before the first editor asks for a candidate.
        lookup(L"", false);
    }
    void Finalize() override {
        sessions_.clear();
        ui_->Hide();
    }
    void OnUpdateUI(std::function<void()> cb) { updateUi_ = std::move(cb); }
    DWORD FindSession(DWORD id) override { return sessions_.contains(id) ? id : 0; }
    DWORD AddSession(LPWSTR raw, EatLine emit = {}) override {
        do { ++lastSession_; } while (!lastSession_ || sessions_.contains(lastSession_));
        auto& s = sessions_[lastSession_];
        s.state.english = english_;
        if (raw) s.inlinePreedit = std::wstring(raw).find(L"client_type=tsf") != std::wstring::npos;
        respond(s, emit);
        return lastSession_;
    }
    DWORD RemoveSession(DWORD id) override {
        sessions_.erase(id);
        if (active_ == id) { active_ = 0; ui_->Hide(); }
        return 0;
    }
    BOOL ProcessKeyEvent(weasel::KeyEvent key, DWORD id, EatLine emit) override {
        auto* info = get(id);
        if (!info) return FALSE;
        active_ = id;
        const bool transportCommit = key.keycode == ibus::Select && !info->state.pendingCommit.empty();
        const bool handled = transportCommit || accept(*info, key);
        respond(*info, emit);
        return handled ? TRUE : FALSE;
    }
    void CommitComposition(DWORD id) override {
        if (auto* info = get(id)) info->state.commit();
    }
    void ClearComposition(DWORD id) override {
        if (auto* info = get(id)) { info->state.clear(); info->state.pendingCommit.clear(); }
        if (active_ == id) ui_->Hide();
    }
    void SelectCandidateOnCurrentPage(size_t index, DWORD id) override {
        if (auto* info = get(id)) info->state.choose(index);
    }
    bool HighlightCandidateOnCurrentPage(size_t index, DWORD id, EatLine emit) override {
        auto* info = get(id);
        return info && info->state.highlight(index) && respond(*info, emit);
    }
    bool ChangePage(bool backward, DWORD id, EatLine emit) override {
        auto* info = get(id);
        return info && info->state.page(backward) && respond(*info, emit);
    }
    void FocusIn(DWORD, DWORD id) override { active_ = id; }
    void FocusOut(DWORD, DWORD id) override {
        if (auto* info = get(id)) info->shiftTap = false;
        if (active_ == id) { active_ = 0; ui_->Hide(); }
    }
    void UpdateInputPosition(RECT const& rect, DWORD id) override {
        if (active_ == id) ui_->UpdateInputPosition(rect);
    }
    void SetOption(DWORD id, const std::string& option, bool value) override {
        if (option == "ascii_mode") if (auto* info = get(id)) {
            setEnglish(*info, value);
        }
    }
private:
    struct SessionInfo {
        korean_weasel::Session state;
        bool inlinePreedit = false;
        bool styleSent = false;
        bool shiftTap = false;
    };
    weasel::UI* ui_;
    DWORD active_ = 0, lastSession_ = 0;
    bool english_ = false;
    std::map<DWORD, SessionInfo> sessions_;
    std::function<void()> updateUi_;
    SessionInfo* get(DWORD id) {
        auto found = sessions_.find(id);
        return found == sessions_.end() ? nullptr : &found->second;
    }
    static std::optional<korean_weasel::Results> lookup(const std::wstring& input, bool jamo) {
        Request request;
        request.text = input;
        request.operation = jamo ? 8 : 1;
        auto reply = AskBroker(GetModuleHandleW(nullptr), request, {});
        if (!reply) return std::nullopt;
        korean_weasel::Results value;
        value.composition = std::move(reply->composition);
        value.initializing = reply->initializing;
        value.candidates.reserve(reply->options.size());
        for (auto& candidate : reply->options) {
            value.candidates.push_back({std::move(candidate.label), std::move(candidate.output)});
        }
        return value;
    }
    void setEnglish(SessionInfo& info, bool on) {
        english_ = on;
        info.state.english = on;
        if (on) info.state.commit();
    }
    bool accept(SessionInfo& info, weasel::KeyEvent key) {
        auto& s = info.state;
        const auto ch = key.keycode;
        const bool released = (key.mask & ibus::RELEASE_MASK) != 0;
        const bool command = (key.mask & (ibus::CONTROL_MASK | ibus::ALT_MASK | ibus::SUPER_MASK)) != 0;
        if (ch == ibus::Shift_L || ch == ibus::Shift_R) {
            if (!released) info.shiftTap = !command;
            else if (std::exchange(info.shiftTap, false) && !command) {
                setEnglish(info, !s.english);
                return true;
            }
            return false;
        }
        if (released) return false;
        info.shiftTap = false;
        if (command) return false;
        if (ch == ibus::F6 && !s.english) {
            if (s.composing() && !s.commit()) return true;
            s.jamo = !s.jamo;
            return true;
        }
        if (s.english) return false;
        if (ch == ibus::Escape && s.composing()) { s.clear(); return true; }
        if (ch == ibus::BackSpace) return s.erase(lookup);
        if (ch == ibus::Page_Up || ch == '-' || ch == '_') return s.page(true);
        if (ch == ibus::Page_Down || ch == '=' || ch == '+') return s.page(false);
        if (ch == ibus::Up || ch == ibus::Down) return s.move(ch == ibus::Up);
        if (ch == ibus::Return || ch == ibus::KP_Enter) return s.composing() ? (s.commit(), true) : false;
        if (ch == ibus::space) return s.commit(L" ");
        if (ch >= '1' && ch <= '9' && s.composing() && s.choose(ch - '1')) return true;
        if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') ||
            (s.composing() && ch >= 0x21 && ch <= 0x7e &&
             ReadSeparationKeys().find(static_cast<wchar_t>(ch)) != std::wstring::npos)) {
            return s.append(static_cast<wchar_t>(ch), lookup);
        }
        if (ch >= 0x21 && ch <= 0x7e) return s.commit(std::wstring(1, static_cast<wchar_t>(ch)));
        return false;
    }
    static std::wstring field(std::wstring value) {
        std::replace(value.begin(), value.end(), L'\r', L' ');
        return escape_string<wchar_t>(value);
    }
    template<class Value>
    static std::wstring archive(const Value& value) {
        std::wstringstream stream;
        { boost::archive::text_woarchive writer(stream); writer << value; }
        return stream.str();
    }
    bool respond(SessionInfo& info, const EatLine& emit) {
        if (!emit) return false;
        auto& s = info.state;
        auto composing = s.composing();
        weasel::Context ctx;
        weasel::Status status;
        status.schema_id = L"korean_roman";
        status.schema_name = L"Korean Roman IME";
        status.ascii_mode = s.english;
        status.composing = composing;
        ctx.preedit.str = s.results.composition;
        ctx.cinfo.currentPage = static_cast<int>(s.pageBegin() / s.pageSize);
        ctx.cinfo.highlighted = static_cast<int>(s.selected - s.pageBegin());
        ctx.cinfo.is_last_page = s.pageEnd() == s.results.candidates.size();
        for (auto i = s.pageBegin(); i < s.pageEnd(); ++i) {
            ctx.cinfo.candies.emplace_back(field(s.results.candidates[i].label.substr(0, 90)));
            ctx.cinfo.labels.emplace_back(std::to_wstring(i - s.pageBegin() + 1));
            ctx.cinfo.comments.emplace_back();
        }
        bool sendStyle = !info.styleSent;
        bool sendCommit = !s.pendingCommit.empty();
        auto line = [&](std::wstring value) { return emit(value); };
        if (!line(std::wstring(L"action=status,config") + (composing ? L",ctx" : L"") +
                  (sendStyle ? L",style" : L"") + (sendCommit ? L",commit" : L"") + L"\n")) return false;
        if (sendCommit && !line(L"commit=" + field(s.pendingCommit) + L"\n")) return false;
        if (!line(L"status.schema_id=korean_roman\n") ||
            !line(L"status.ascii_mode=" + std::to_wstring(s.english) + L"\n") ||
            !line(L"status.composing=" + std::to_wstring(composing) + L"\n") ||
            !line(L"status.disabled=0\n") ||
            !line(L"status.full_shape=0\n") ||
            !line(L"config.inline_preedit=" + std::to_wstring(info.inlinePreedit) + L"\n")) return false;
        if (composing) {
            const auto n = std::to_wstring(ctx.preedit.str.size());
            if (!line(L"ctx.preedit=" + field(ctx.preedit.str) + L"\n") ||
                !line(L"ctx.preedit.cursor=0," + n + L"," + n + L"\n")) return false;
            if (!ctx.cinfo.empty() && !line(L"ctx.cand=" + archive(ctx.cinfo) + L"\n")) return false;
        }
        if (sendStyle && !line(L"style=" + archive(ui_->style()) + L"\n")) return false;
        if (!line(L".\n")) return false;
        info.styleSent = true;
        s.pendingCommit.clear();
        // TSF draws client-side UI (including host-integrated Search); the
        // legacy IMM client needs a candidate panel drawn by the server.
        if (!info.inlinePreedit && composing && !ctx.cinfo.empty()) {
            ui_->Update(ctx, status);
            ui_->Show();
        } else ui_->Hide();
        if (updateUi_) updateUi_();
        return true;
    }
};
