(ns loretile.core
  (:require [reagent.dom.client :as rdc]
            [loretile.notice :as notice]
            [loretile.i18n :as i18n]
            [loretile.llm :as llm]
            [loretile.chat :as chat]
            [loretile.changesets :as cs]
            [loretile.conversations :as conv]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.tool-defs]                ; registers the assistant's read tools
            [loretile.ui :as ui]
            [loretile.vectors :as vectors]))

(defonce root (atom nil))

;; every textarea grows with its text, no inner scrollbar (Denis 2026-12-03:
;; «growing input fields like in kintale»): CSS `field-sizing: content` where
;; the browser has it; elsewhere (Firefox) this sizes one as it is typed in
;; or focused
(defonce ^:private grow-fallback
  (when-not (and (exists? js/CSS) (.supports js/CSS "field-sizing" "content"))
    (let [fit! (fn [^js e]
                 (let [el (.-target e)]
                   (when (= "TEXTAREA" (.-tagName el))
                     (set! (.. el -style -height) "auto")
                     (set! (.. el -style -height) (str (+ 2 (.-scrollHeight el)) "px")))))]
      (.addEventListener js/document "input" fit! true)
      (.addEventListener js/document "focusin" fit! true)
      true)))

(defn ^:export init []
  ;; clickjacking (security review 2026-10-03): frame-ancestors can't be set in
  ;; a meta tag and this host sends no headers, so refuse to run framed — a
  ;; hostile page can't trick taps on «Принять» or delete through an iframe
  (cond
    (not (identical? js/window.top js/window.self))
    (set! (.. js/document -body -textContent) "Loretile cannot run inside a frame.")
    ;; the app has no browser-only mode: a page the Loretile server did not
    ;; serve (no <meta name="loretile-backend">) says so, and nothing else
    (nil? llm/backend)
    (set! (.. js/document -body -textContent) (i18n/t :ui/needs-server))
    :else
    (.then (store/load!) (fn []
  ;; each tab keeps its own open graph; one that went from under it — deleted in another
  ;; tab, or no longer the server's to this person —: a neutral notice (none when the banner
  ;; says what went with it) — when this tab is looked at, not while hidden — and this tab
  ;; lands on the Graphs view (at boot, where its address says)
  (reset! store/on-gone (fn [text]
                          (when @root (ui/goto! "#/graphs"))
                          (when text
                            (let [say! #(notice/notice! {:kind :info :text text})]
                              (if js/document.hidden
                                (.addEventListener js/document "visibilitychange" say! #js {:once true})
                                (say!))))))
  (sync/start!)                     ; graphs kept by the server, edits server-first (wiki/Graph-Store.md)
  ;; every graph waits (≤ 4 s) for the server's rows — the page's graph is
  ;; the server's projection (wiki/Graph-Store.md § Backend mode) — and for
  ;; its list of graphs (titles, archived, which demos exist)
  (.then (js/Promise.race #js [(js/Promise.all #js [(sync/boot-kg!) (sync/refresh-list!)])
                               (js/Promise. (fn [ok] (js/setTimeout ok 4000)))])
         (fn []
  (vectors/load!)
  (chat/restore!)
  (cs/refresh!)                     ; changesets the server holds for it (wiki/Changesets.md)
  (conv/watch!)                     ; conversations kept current, the badge too (wiki/Code.md § Conversations)
  (ui/apply-theme!)
  (store/watch-other-tabs!)
  (store/watch-typed!)
  (set! (.-lang js/document.documentElement) (name @i18n/locale))
  (ui/boot-route!)                  ; a link to a graph wins, but a reload keeps the tab's own
  ;; a first visit opens no graph: the app shows the Graphs view (ui/app)
  (js/window.addEventListener "hashchange" ui/read-route!)
  (ui/global-keys!)
  (reset! root (rdc/create-root (js/document.getElementById "app")))
  (rdc/render @root [ui/app])))))))
