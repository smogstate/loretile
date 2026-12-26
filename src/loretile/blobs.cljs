(ns loretile.blobs
  "Content-addressed blob store — the documents the KG is grounded in.
   Git never sees a blob: the log references {hash}; bytes live here.
   M0: the browser's origin-private file system (OPFS). Online: the org
   bucket under the same names — moving is a copy, no event changes.
   Every fn fails soft (nil) where OPFS is unavailable — on plain http under
   any name but localhost there is none."
  (:require [promesa.core :as p])
  (:import (goog.crypt Sha256)))

(defn- root []
  (if-let [s (.-storage js/navigator)] (.getDirectory s) (p/rejected (ex-info "this page has no file storage" {}))))

(defn sha-256
  "SHA-256 of `data` (an ArrayBuffer or a Uint8Array) → promise of its 32
   bytes, a Uint8Array: the browser's own, or — on plain http under any name
   but localhost it has none — goog.crypt's, a slice at a time with the page
   alive between them."
  [data]
  (let [u (js/Uint8Array. data) n (.-length u) step 0x80000]
    (if-let [own (.-subtle js/crypto)]
      (p/let [d (.digest own "SHA-256" u)] (js/Uint8Array. d))
      (let [h (Sha256.)]
        (p/loop [i 0]
          (.update h (.subarray u i (+ i step)))
          (if (< (+ i step) n)
            (p/let [_ (p/delay 0)] (p/recur (+ i step)))
            (js/Uint8Array. (.digest h))))))))

(defn hex "Bytes as lower-case hex." [bytes]
  (apply str (map #(.padStart (.toString % 16) 2 "0") bytes)))

(defn put!
  "name → bytes (Blob/ArrayBuffer) or text. Resolves to nil either way."
  [name data]
  (-> (p/let [dir (root)
              fh (.getFileHandle dir name #js {:create true})
              w (.createWritable fh)]
        (p/do (.write w data) (.close w)))
      (p/catch (fn [_] nil))))

(defn get-file [name]
  (-> (p/let [dir (root) fh (.getFileHandle dir name)] (.getFile fh))
      (p/catch (fn [_] nil))))

(defn get-text [name]
  (p/let [f (get-file name)] (when f (.text f))))

(defn names []
  (-> (p/let [dir (root)]
        (let [it (.keys dir)]
          (p/loop [acc []]
            (p/let [r (.next it)]
              (if (.-done r) acc (p/recur (conj acc (.-value r))))))))
      (p/catch (fn [_] []))))

(defn save-all-to-folder!
  "Copy every blob into a folder the curator picks (a synced drive, a NAS —
   not the repo). Needs a user gesture; Chrome's File System Access API.
   Resolves to the number of files written."
  []
  (p/let [dir (js/window.showDirectoryPicker #js {:mode "readwrite"})
          ns (names)]
    (p/let [_ (p/all (for [n ns]
                       (p/let [f (get-file n)
                               fh (.getFileHandle dir n #js {:create true})
                               w (.createWritable fh)]
                         (p/do (.write w f) (.close w)))))]
      (count ns))))
