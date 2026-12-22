(ns loretile.msgtext-test
  "A message's formatting (loretile.msgtext): every mark, links only http(s),
   mentions, and text that never becomes HTML."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.msgtext :as mt]))

(deftest marks-links-and-mentions
  (testing "inline marks"
    (is (= ["a " [:strong "b"] " " [:strong "c"] " " [:em "d"] " " [:s "e"] " " [:code "f *g*"]]
           (mt/parse "a *b* **c** _d_ ~e~ `f *g*`")))
    (is (= [[:strong "x " [:em "y"]]] (mt/parse "**x _y_**")) "nested")
    (is (= ["snake_case_name and 2 * 3 * 4"] (mt/parse "snake_case_name and 2 * 3 * 4")) "no mark inside a word or around spaces"))
  (testing "a code block keeps its text whole"
    (is (= ["see " [:pre [:code "x = *1*\ny"]] " done"] (mt/parse "see ```\nx = *1*\ny\n``` done")))
    (is (= ["open ```code"] (mt/parse "open ```code")) "an unclosed block is text"))
  (testing "links: http(s) only, a closing punctuation left out"
    (is (= ["go " [:a {:href "https://ex.com/a?b=1" :target "_blank" :rel "noopener noreferrer"} "https://ex.com/a?b=1"] "."]
           (mt/parse "go https://ex.com/a?b=1.")))
    (is (= ["javascript:alert(1)"] (mt/parse "javascript:alert(1)"))))
  (testing "line breaks"
    (is (= ["a" [:br] "b"] (mt/parse "a\nb"))))
  (testing "mentions: the longest name first, the reader's own marked"
    (is (= ["hi " [:span.conv-at {:class nil} "@Ann Lee"] " and " [:span.conv-at {:class "me"} "@Bo"]]
           (mt/parse "hi @Ann Lee and @Bo" {:names ["Ann" "Ann Lee" "Bo"] :me "Bo"}))))
  (testing "text is text: no HTML ever"
    (is (= ["<script>alert(1)</script>"] (mt/parse "<script>alert(1)</script>")))))
