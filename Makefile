.PHONY: install engines model test-server repl dev release test checks evals mcp server docker smoke bundle check-landing clean-tree deploy-landing deploy-contact publish

# loretile.com — AWS: a private S3 bucket (eu-central-1) behind CloudFront
# EI8ICMECY7YR4 (ACM cert for apex + www, auto-renewed through CNAMEs in the
# Route 53 zone; a CloudFront function 301s www to the apex). Deploys as the
# IAM user loretile-deploy (aws profile `loretile`: this bucket, nothing else).
# The landing only: the app needs its server (the Docker image).
BUCKET := loretile-landing
AWS := aws --profile loretile

# Version stamp = git short hash: what the landing and the bundle say they
# are — so a deploy must BE that commit: clean-tree refuses a dirty tree.
GIT_COMMIT := $(shell git log -1 --format='%h' 2>/dev/null || echo "dev")

clean-tree:
	@git diff --quiet HEAD -- . || \
		(echo "Deploy refused — uncommitted changes; commit first:" && git status --short -- . && exit 1)

install:
	npm install

# Exercise runtimes (wiki/Exercises.md), served from js/ like pdf.js but
# copied from node_modules rather than committed (~30 MB of wasm):
# PGlite (real Postgres) finds its .wasm/.data next to index.js; Pyodide
# (Python) is loaded by the committed worker js/pyrunner.js from js/pyodide/.
PGLITE := node_modules/@electric-sql/pglite/dist
PYODIDE := node_modules/pyodide
# The server's embedding model (concept vectors with no embeddings gateway
# configured: server/src/loretile/server/embed.clj). Fetched once from Hugging
# Face at a pinned revision into public/models/, not committed (~118 MB).
EMBED_MODEL := Xenova/paraphrase-multilingual-MiniLM-L12-v2
EMBED_REV := 2c4055b12046f11709e9df2c122e59ffbdc2f900
EMBED_DIR := public/models/$(EMBED_MODEL)
EMBED_FILES := config.json tokenizer.json tokenizer_config.json onnx/model_quantized.onnx
engines: install
	@mkdir -p public/js/pglite public/js/pyodide
	@cp $(PGLITE)/*.js $(PGLITE)/*.wasm $(PGLITE)/pglite.data public/js/pglite/
	@cp $(PYODIDE)/pyodide.mjs $(PYODIDE)/pyodide.asm.mjs $(PYODIDE)/pyodide.asm.wasm \
	    $(PYODIDE)/python_stdlib.zip $(PYODIDE)/pyodide-lock.json public/js/pyodide/
	@$(MAKE) --no-print-directory model

model:
	@for f in $(EMBED_FILES); do \
	  [ -s $(EMBED_DIR)/$$f ] && continue; \
	  mkdir -p $$(dirname $(EMBED_DIR)/$$f); echo "fetching $(EMBED_MODEL) $$f"; \
	  curl -sfL -o $(EMBED_DIR)/$$f.part https://huggingface.co/$(EMBED_MODEL)/resolve/$(EMBED_REV)/$$f \
	    && mv $(EMBED_DIR)/$$f.part $(EMBED_DIR)/$$f || { rm -f $(EMBED_DIR)/$$f.part; exit 1; }; \
	done

dev: engines
	npx shadow-cljs watch app

release: engines
	npx shadow-cljs release app

test:
	npx shadow-cljs compile test && node out/test.js
	@node test/i18n-check.js
	@node test/no-addon-content-check.js
	@python3 kg/loretile/build.py --check
	@node test/evals/score-test.js >/dev/null

# every browser check, J at a time; each starts its own server (test/lib/app.js)
# over public/ — build it first (`npm run dev` or `make release`). One log per
# check in out/checks/, the summary in out/checks/summary.txt
J ?= 8
# the server's tests (projection, event store)
test-server:
	cd server && node ../test/lib/tmp.js clojure -M:test

# a Clojure REPL for this checkout's server, on this machine only (server/.nrepl-port):
# python3 server/repl_eval.py '(code)' — one test in a second, no JVM start each time
repl:
	cd server && exec node ../test/lib/tmp.js clojure -M:test:repl

checks:
	@mkdir -p out/checks
	@ls test/*-check.js | grep -v -e i18n-check -e no-addon-content-check -e mcp-check -e landing-check -e scale40k-server-check \
	  | xargs -P $(J) -I{} sh -c 'n=$$(basename {} -check.js); if timeout 600 node {} > out/checks/$$n.log 2>&1; then echo "OK   $$n"; else echo "FAIL $$n"; fi' \
	  | tee out/checks/summary.txt
	@! grep -q FAIL out/checks/summary.txt

# EVALS: a REAL model through the app's pipeline, ontology extraction scored (test/evals/README.md).
# Not in test or checks: it needs a gateway and spends tokens. N=3 CASES=… DOORS=file,drop,words COMPARE=<earlier.json>
evals:
	@N=$(N) CASES=$(CASES) DOORS=$(DOORS) node test/evals/run.js $(if $(CONFIG),--config $(CONFIG)) $(if $(COMPARE),--compare $(COMPARE))

# the MCP server over a log.edn — `claude mcp add loretile -- node $(PWD)/out/mcp.js /path/to/log.edn`
mcp:
	npx shadow-cljs release mcp
	@node test/mcp-check.js

# The Loretile server (server/, wiki: CLAUDE.md § Release and deploy) over
# public/ as it stands — beside `make dev`, or after `make release`.
# CONFIG=file:///path/config.edn; settings also from env
server:
	cd server && SERVER_PUBLIC_DIR=$(CURDIR)/public LORETILE_CONFIG=$(CONFIG) clojure -J--enable-native-access=ALL-UNNAMED -M -m loretile.server.main

# The same as one image: the app with its server, run with a config
docker:
	docker build --build-arg VERSION=$(VERSION) -t loretile:$(VERSION) .

# The app as the server serves it (the Docker image's public/): the release
# main.js, pdf.js, both exercise runners and their engines, the demo logs the
# server seeds from, the server's embedding model, index.html stamped with the
# version. There is no browser-only bundle: the app needs its server.
VERSION ?= $(GIT_COMMIT)
BUNDLE := dist/loretile-app
DEMOS := pack-core pack-fibo-credit learning-model session-model platform-model platform guide business-model
LOCALES := ru de en
bundle: release
	@rm -rf $(BUNDLE) && mkdir -p $(BUNDLE)/css $(BUNDLE)/js $(BUNDLE)/demo $(BUNDLE)/models
	@cp public/icon.svg $(BUNDLE)/
	@cp public/css/app.css public/css/driver.css $(BUNDLE)/css/
	@cp public/js/main.js public/js/pdf.min.mjs public/js/pdf.worker.min.mjs \
	    public/js/pyrunner.js public/js/pgrunner.js $(BUNDLE)/js/
	@cp -R public/js/pglite public/js/pyodide $(BUNDLE)/js/
	@cp -R public/models/. $(BUNDLE)/models/
	@# the version the drawer shows (ui/app-version): without it every release said «v dev»
	@sed 's|<meta charset="utf-8">|<meta charset="utf-8">\n<meta name="loretile-version" content="$(VERSION)">|' public/index.html > $(BUNDLE)/index.html
	@grep -q '<meta name="loretile-version" content="$(VERSION)">' $(BUNDLE)/index.html || { echo "index.html: the version was not written"; exit 1; }
	@for d in $(DEMOS); do for l in $(LOCALES); do cp kg/demo/$$d.$$l.edn $(BUNDLE)/demo/ || exit 1; done; done
	@# the saved filters demo ontologies ship with (loretile.server.demos/seed-filters!)
	@cp kg/demo/*.filters.edn kg/demo/*.tiles.edn $(BUNDLE)/demo/
	@# the app's own images: the guide's screenshots (kg/demo/shots-courses.js; its log names them img/guide/…)
	@cp -R public/img $(BUNDLE)/
	@echo "$(BUNDLE) ($$(du -sh $(BUNDLE) | cut -f1))"

# boot the release bundle behind the server, headless: it renders, nothing
# errors; with demos off it offers no demo and never asks for one
smoke: release
	@node test/smoke.js

# put FILE KEY CONTENT-TYPE CACHE
define put
$(AWS) s3 cp --only-show-errors --content-type "$(3)" --cache-control "$(4)" $(1) s3://$(BUCKET)/$(2)
endef

# The landing is written entirely by its inline script — a runtime error
# is a blank page, so the gate boots it in a browser (kintale lesson).
check-landing:
	@node test/landing-check.js

deploy-landing: clean-tree check-landing
	@echo "Deploying landing to s3://$(BUCKET) (v=$(GIT_COMMIT))..." && \
	sed -e 's|@VERSION@|$(GIT_COMMIT)|' -e "s|@CONTACT_URL@|$$(cat landing/contact/url.txt 2>/dev/null || echo @CONTACT_URL@)|" -e "s|@DEMO_URL@|$$(cat landing/demo-url.txt 2>/dev/null || echo @DEMO_URL@)|" landing/index.html > .landing.html && \
	$(call put,.landing.html,index.html,text/html; charset=utf-8,no-cache) && \
	$(call put,public/icon.svg,icon.svg,image/svg+xml,max-age=86400) && \
	for f in docs/img/*.png; do $(call put,$$f,img/$$(basename $$f),image/png,max-age=86400) || exit 1; done && \
	rm -f .landing.html && \
	echo "Deployed: https://loretile.com (v $(GIT_COMMIT))"

# The contact form's function (landing/contact): setup.sh makes it once, as an
# account admin (`aws login`); this updates its code alone.
deploy-contact:
	@node test/contact-check.js >/dev/null && \
	zip -qj .contact.zip landing/contact/index.mjs && \
	aws --region eu-central-1 lambda update-function-code --function-name loretile-contact --zip-file fileb://.contact.zip >/dev/null; \
	s=$$?; rm -f .contact.zip; [ $$s -eq 0 ] && echo "Deployed the contact function"

# Public AGPL copy: one squashed "Snapshot <hash>" commit per publish, wiki/
# left out (design notes stay private). This repo stays the working one.
PUBLIC_REPO ?= https://github.com/smogstate/loretile.git
publish: clean-tree
	@rm -rf .publish && git clone -q $(PUBLIC_REPO) .publish && \
	find .publish -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} + && \
	git archive HEAD -- . ':(exclude)wiki' ':(exclude)CLAUDE.md' | tar -x -C .publish && \
	cd .publish && git add -A && \
	if git diff --cached --quiet; then echo "Nothing new to publish"; else \
		git commit -qm "Snapshot $(GIT_COMMIT)" && git push -q origin HEAD:master && \
		echo "Published $(GIT_COMMIT) to $(PUBLIC_REPO)"; fi && \
	cd .. && rm -rf .publish
