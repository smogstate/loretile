(ns loretile.server.test-runner
  "Every server test: `cd server && clojure -M:test`."
  (:require [clojure.test :refer [run-tests]]
            [loretile.server.access-test]
            [loretile.server.active-role-test]
            [loretile.server.addons-test]
            [loretile.server.cache-test]
            [loretile.server.cards-test]
            [loretile.server.conversations-test]
            [loretile.server.delegation-test]
            [loretile.server.events-test]
            [loretile.server.graphs-test]
            [loretile.server.home-test]
            [loretile.server.include-test]
            [loretile.server.includes-test]
            [loretile.server.llm-cap-test]
            [loretile.server.main-test]
            [loretile.server.oidc-test]
            [loretile.server.people-test]
            [loretile.server.packages-test]
            [loretile.server.projection-test]
            [loretile.server.releases-test]
            [loretile.server.review-test]
            [loretile.server.scenes-test]
            [loretile.server.schema-test]
            [loretile.server.typed-update-test]
            [loretile.server.validate-test]
            [loretile.server.vault-test]
            [loretile.server.versions-test]))

(defn -main [& _]
  (let [{:keys [fail error]} (run-tests 'loretile.server.access-test 'loretile.server.active-role-test 'loretile.server.addons-test 'loretile.server.cache-test 'loretile.server.cards-test 'loretile.server.conversations-test 'loretile.server.delegation-test 'loretile.server.packages-test 'loretile.server.projection-test 'loretile.server.releases-test 'loretile.server.review-test 'loretile.server.events-test 'loretile.server.graphs-test 'loretile.server.home-test 'loretile.server.include-test 'loretile.server.includes-test 'loretile.server.llm-cap-test 'loretile.server.main-test 'loretile.server.oidc-test 'loretile.server.people-test 'loretile.server.scenes-test 'loretile.server.schema-test 'loretile.server.typed-update-test 'loretile.server.validate-test 'loretile.server.vault-test 'loretile.server.versions-test)]
    (shutdown-agents)
    (System/exit (if (zero? (+ fail error)) 0 1))))
