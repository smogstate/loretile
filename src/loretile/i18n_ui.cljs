(ns loretile.i18n-ui
  "Editor strings (:ui/…). Every entry carries ru, de AND en — test/i18n-check.js fails otherwise.")

(def strings
  {;; window chrome (win-tools)
   :ui/minimize {:ru "Свернуть" :de "Minimieren" :en "Minimize"}
   :ui/restore {:ru "Восстановить" :de "Wiederherstellen" :en "Restore"}
   :ui/maximize {:ru "Развернуть" :de "Maximieren" :en "Maximize"}
   :ui/close {:ru "Закрыть" :de "Schließen" :en "Close"}

   ;; map / node
   :ui/node-stale-suffix {:ru " · устарело" :de " · veraltet" :en " · stale"}
   :ui/ghost-hint {:ru "предложение — в чате" :de "Vorschlag — im Chat" :en "proposal — in chat"}
   :ui/empty-or {:ru "…или посмотрите на готовый:" :de "…oder sehen Sie sich einen fertigen an:" :en "…or look at a finished one:"}
   :ui/topic {:ru "Тема" :de "Thema" :en "Topic"}
   :ui/assistant {:ru "Ассистент" :de "Assistent" :en "Assistant"}

   ;; new-concept-form
   :ui/new-topic-heading {:ru " Новая тема" :de " Neues Thema" :en " New topic"}
   :ui/topic-name-placeholder {:ru "Название темы" :de "Themenname" :en "Topic name"}
   :ui/definition-placeholder {:ru "Определение (одна проверяемая идея)"
                                :de "Definition (eine prüfbare Idee)"
                                :en "Definition (one testable idea)"}
   :ui/topic-added {:ru "Добавлено: «{title}»" :de "Hinzugefügt: „{title}“" :en "Added: “{title}”"}
   :ui/add {:ru "Добавить" :de "Hinzufügen" :en "Add"}
   :ui/cancel {:ru "Отмена" :de "Abbrechen" :en "Cancel"}
   ;; Processes — the Flow add-on's views (loretile.processes), only where it is installed
   :ui/processes {:ru "Процессы" :de "Prozesse" :en "Processes"}
   :ui/proc-all {:ru "Все процессы" :de "Alle Prozesse" :en "All processes"}
   :ui/proc-unavailable {:ru "Процессы сейчас недоступны" :de "Prozesse sind gerade nicht verfügbar" :en "Processes are unavailable right now"}
   ;; the case page: what it waits on, and the decision right there (processes/waiting)
   :ui/proc-waiting {:ru "Ждёт решения: {who} — шаг «{step}»" :de "Wartet auf die Entscheidung: {who} — Schritt „{step}“" :en "Waiting for {who} to decide — step “{step}”"}
   :ui/proc-waited {:ru "Шаг «{step}» решён — дело идёт дальше" :de "Schritt „{step}“ ist entschieden — der Vorgang geht weiter" :en "Step “{step}” is decided — the case moves on"}
   :ui/proc-due {:ru "срок {when}" :de "fällig {when}" :en "due {when}"}
   :ui/proc-anyone {:ru "любой участник" :de "jede Person" :en "anyone"}
   :ui/proc-why-initiator {:ru "Вы начали это дело — решает другой человек с ролью «{role}»"
                           :de "Sie haben diesen Vorgang begonnen — eine andere Person mit der Rolle „{role}“ entscheidet"
                           :en "You started this case — another {role} decides"}
   :ui/proc-why-excluded {:ru "Вы решали более ранний шаг этого дела — решает другой человек с ролью «{role}»"
                          :de "Sie haben einen früheren Schritt dieses Vorgangs entschieden — eine andere Person mit der Rolle „{role}“ entscheidet"
                          :en "You decided an earlier step of this case — another {role} decides"}
   :ui/proc-why-role {:ru "Этот шаг решает только роль «{role}»" :de "Diesen Schritt entscheidet nur die Rolle „{role}“" :en "Only a {role} decides this step"}
   :ui/proc-why-decided {:ru "Решение: {outcome} — {name}, {when}" :de "Entschieden: {outcome} — {name}, {when}" :en "Decided: {outcome} — by {name}, {when}"}
   :ui/proc-cancel-confirm {:ru "Отменить это дело? Оно остановится там, где сейчас, и дальше не пойдёт."
                            :de "Diesen Vorgang abbrechen? Er hält an, wo er steht, und läuft nicht weiter."
                            :en "Cancel this case? It stops where it is and goes no further."}
   :ui/task-confirm-end {:ru "«{outcome}» — на этом дело закончится. Подтвердить?" :de "„{outcome}“ beendet den Vorgang. Bestätigen?" :en "“{outcome}” ends the case. Confirm?"}
   :ui/task-open-case {:ru "Открыть дело" :de "Vorgang öffnen" :en "Open the case"}
   :ui/confirm {:ru "Подтвердить" :de "Bestätigen" :en "Confirm"}
   :ui/confirm-back {:ru "Назад" :de "Zurück" :en "Back"}
   :ui/proc-decide-unavailable {:ru "Процессы недоступны — ничего не решено, попробуйте чуть позже"
                                :de "Prozesse sind nicht verfügbar — nichts wurde entschieden, versuchen Sie es gleich noch einmal"
                                :en "Processes are unavailable — nothing was decided, try again shortly"}
   :ui/proc-none {:ru "В графах, которые вы читаете, процессов нет." :de "In den Graphen, die Sie lesen, gibt es keine Prozesse." :en "No processes in the graphs you can read."}
   :ui/proc-not-found {:ru "Не найдено — или у вас нет доступа." :de "Nicht gefunden — oder kein Zugriff." :en "Not found — or not yours to read."}
   ;; the Processes page's one line, and a process's version as a person reads it (the release's id only under «Details»)
   :ui/proc-intro {:ru "Процесс — это набор шагов; каждое дело — один его проход, от начала до конца."
                   :de "Ein Prozess ist eine Folge von Schritten; jeder Vorgang ist ein Durchlauf, vom Anfang bis zum Ende."
                   :en "A process is a set of steps; each case is one run of it, from start to finish."}
   :ui/proc-version {:ru "Версия {n}" :de "Version {n}" :en "Version {n}"}
   :ui/proc-version-since {:ru "Версия {n} · действует с {date}" :de "Version {n} · gilt seit {date}" :en "Version {n} · in use since {date}"}
   :ui/proc-no-release {:ru "Пока не действует — нет одобренной версии" :de "Noch nicht in Gebrauch — keine Version freigegeben" :en "Not in use yet — no version approved"}
   :ui/proc-details {:ru "Подробнее" :de "Details" :en "Details"}
   :ui/proc-in-use-since {:ru "действует с {date}" :de "gilt seit {date}" :en "in use since {date}"}
   ;; the list's chips (listing/filter-bar, as the Graphs view's)
   :ui/proc-filter-running {:ru "В работе" :de "Laufend" :en "Running"}
   :ui/proc-filter-attention {:ru "Требуют внимания" :de "Brauchen Aufmerksamkeit" :en "Needs attention"}
   :ui/proc-filter-unused {:ru "Не действуют" :de "Nicht in Gebrauch" :en "Not in use"}
   :ui/proc-filter-none {:ru "Под этот выбор ни один процесс не подходит." :de "Kein Prozess passt zu dieser Auswahl." :en "No process matches this choice."}
   :ui/proc-release {:ru "Выпуск {version}" :de "Release {version}" :en "Release {version}"}
   :ui/proc-approved-by {:ru "одобрил(а) {name}" :de "freigegeben von {name}" :en "approved by {name}"}
   :ui/proc-in-graph {:ru "Хранится в графе «{graph}»" :de "Im Graphen „{graph}“" :en "Kept in the graph “{graph}”"}
   :ui/proc-state-running {:ru "в работе" :de "läuft" :en "running"}
   :ui/proc-state-parked {:ru "остановлено" :de "angehalten" :en "on hold"}
   :ui/proc-state-failed {:ru "сбой" :de "fehlgeschlagen" :en "failed"}
   :ui/proc-state-completed {:ru "завершено" :de "abgeschlossen" :en "completed"}
   :ui/proc-state-cancelled {:ru "отменено" :de "abgebrochen" :en "cancelled"}
   ;; how a case ended (Flow pack 1.10.0, an end step's `end-state`)
   :ui/proc-end-approved {:ru "одобрено" :de "genehmigt" :en "approved"}
   :ui/proc-end-rejected {:ru "отклонено" :de "abgelehnt" :en "rejected"}
   :ui/proc-end-withdrawn {:ru "отозвано" :de "zurückgezogen" :en "withdrawn"}
   :ui/proc-end-cancelled {:ru "отменено" :de "abgebrochen" :en "cancelled"}
   :ui/proc-end-done {:ru "готово" :de "erledigt" :en "done"}
   :ui/proc-end-state {:ru "итог: {state}" :de "Ende: {state}" :en "ended: {state}"}
   ;; the process page's tabs, its start event, its Cases tab (processes/process-page)
   :ui/proc-tab-definition {:ru "Схема" :de "Ablauf" :en "Definition"}
   :ui/proc-start {:ru "Начать" :de "Starten" :en "Start"}
   :ui/proc-start-aria {:ru "Начать дело процесса «{name}»" :de "Einen Vorgang von „{name}“ starten" :en "Start a case of “{name}”"}
   :ui/proc-start-here {:ru "Дела этого процесса начинаются здесь — их начинает человек." :de "Vorgänge dieses Prozesses beginnen hier — eine Person startet sie." :en "Cases of this process start here — by a person."}
   :ui/proc-start-here-auto {:ru "Дела этого процесса начинаются здесь — их начинает человек или они начинаются сами: {list}."
                             :de "Vorgänge dieses Prozesses beginnen hier — eine Person startet sie, oder sie beginnen von selbst: {list}."
                             :en "Cases of this process start here — by a person, or automatically: {list}."}
   :ui/proc-cf-mine {:ru "Ждут меня" :de "Warten auf mich" :en "Waiting for me"}
   :ui/proc-cf-started-me {:ru "Начаты мной" :de "Von mir begonnen" :en "Started by me"}
   :ui/proc-cf-held {:ru "Остановлены" :de "Angehalten" :en "On hold"}
   :ui/proc-cf-ended {:ru "Завершены" :de "Beendet" :en "Ended"}
   :ui/proc-case-waits {:ru "ждёт: {who}" :de "wartet auf: {who}" :en "waits for {who}"}
   :ui/proc-case-started-on {:ru "начато {date}" :de "begonnen am {date}" :en "started {date}"}
   :ui/proc-case-filter-none {:ru "Под этот выбор ни одно дело не подходит." :de "Kein Vorgang passt zu dieser Auswahl." :en "No case matches this choice."}
   :ui/proc-health-ok {:ru "Flow на связи" :de "Flow ist erreichbar" :en "Flow is reachable"}
   :ui/proc-seen {:ru "последний ответ {when}" :de "zuletzt erreicht {when}" :en "last seen {when}"}
   :ui/proc-parked {:ru "остановленных дел: {n}" :de "angehaltene Vorgänge: {n}" :en "cases on hold: {n}"}
   :ui/proc-diagram {:ru "Схема процесса" :de "Prozessdiagramm" :en "Process diagram"}
   :ui/proc-deadline {:ru "по сроку" :de "bei Fristablauf" :en "on deadline"}
   :ui/proc-cases {:ru "Дела" :de "Vorgänge" :en "Cases"}
   :ui/proc-no-cases {:ru "Дел пока нет — начните первое." :de "Noch keine Vorgänge — starten Sie einen." :en "No cases yet — start one."}
   :ui/proc-ladder {:ru "Лестница решения" :de "Entscheidungsleiter" :en "Decision ladder"}
   :ui/proc-rung-rules {:ru "правила" :de "Regeln" :en "rules"}
   :ui/proc-rung-ai {:ru "ИИ" :de "KI" :en "AI"}
   :ui/proc-rung-person {:ru "человек" :de "Mensch" :en "person"}
   :ui/proc-auto-threshold {:ru "ИИ решает сам, когда нижняя граница не ниже {th} и ответов людей не меньше {n}"
                            :de "Die KI entscheidet allein, wenn die Untergrenze mindestens {th} ist und mindestens {n} Antworten von Menschen vorliegen"
                            :en "The AI decides alone when the lower bound reaches {th} on at least {n} people's labels"}
   :ui/proc-never-auto {:ru "ИИ сам не решает: порога нет" :de "Die KI entscheidet nie allein: keine Schwelle" :en "The AI never decides alone: no threshold"}
   :ui/proc-person-only {:ru "только человек: {list}" :de "nur ein Mensch: {list}" :en "a person only: {list}"}
   :ui/proc-spot {:ru "выборочная проверка: {p}" :de "Stichprobe: {p}" :en "spot checks: {p}"}
   :ui/proc-accuracy {:ru "Измеренная точность по исходам" :de "Gemessene Genauigkeit je Ergebnis" :en "Measured accuracy per outcome"}
   :ui/proc-col-outcome {:ru "Исход" :de "Ergebnis" :en "Outcome"}
   :ui/proc-col-labels {:ru "Верно / ответов людей" :de "Richtig / Antworten von Menschen" :en "Correct / people's labels"}
   :ui/proc-col-bound {:ru "Нижняя граница Уилсона" :de "Wilson-Untergrenze" :en "Wilson lower bound"}
   :ui/proc-col-threshold {:ru "Порог" :de "Schwelle" :en "Threshold"}
   :ui/proc-accuracy-none {:ru "Решений с измерениями пока нет." :de "Noch keine Entscheidungen mit Messwerten." :en "No decisions with measurements yet."}
   :ui/proc-accuracy-gap {:ru "Ответы людей хранит Flow; здесь — цифры, которые записали последние решения."
                          :de "Die Antworten von Menschen bewahrt Flow; hier stehen die Zahlen, die die letzten Entscheidungen festhielten."
                          :en "People's labels are kept in Flow; shown here are the figures the latest decisions recorded."}
   :ui/proc-recent {:ru "Последние решения" :de "Letzte Entscheidungen" :en "Recent decisions"}
   :ui/proc-checks {:ru "Проверки действующей версии" :de "Prüfungen der gültigen Version" :en "Checks of the version in use"}
   :ui/proc-timeline {:ru "Ход дела" :de "Verlauf des Vorgangs" :en "Timeline"}
   :ui/proc-who-ai {:ru "ИИ · {name}" :de "KI · {name}" :en "AI · {name}"}
   :ui/proc-who-system {:ru "система" :de "System" :en "system"}
   :ui/proc-running-now {:ru "идёт сейчас" :de "läuft gerade" :en "in progress"}
   :ui/proc-outcome {:ru "исход: {o}" :de "Ergebnis: {o}" :en "outcome: {o}"}
   :ui/proc-advice {:ru "Совет ИИ — решает человек" :de "Rat der KI — ein Mensch entscheidet" :en "AI advice — a person decides"}
   :ui/proc-evidence {:ru "основание: верно {labels}, нижняя граница {lb}, порог {th}" :de "Grundlage: richtig {labels}, Untergrenze {lb}, Schwelle {th}"
                      :en "evidence: {labels} correct, lower bound {lb}, threshold {th}"}
   :ui/proc-climbed {:ru "выше по лестнице: {why}" :de "die Leiter hinauf: {why}" :en "handed up: {why}"}
   :ui/proc-status-success {:ru "успех" :de "Erfolg" :en "success"}
   :ui/proc-status-error {:ru "ошибка" :de "Fehler" :en "error"}
   :ui/proc-conversation {:ru "Обсуждение дела" :de "Diskussion des Vorgangs" :en "The case's conversation"}
   :ui/home-kind-processes {:ru "Процессы" :de "Prozesse" :en "Processes"}
   :ui/home-kind-flow-health {:ru "Состояние Flow" :de "Flow-Status" :en "Flow status"}
   ;; the KPI page (loretile.kpi)
   :ui/kpi {:ru "KPI" :de "KPI" :en "KPIs"}
   :ui/kpi-period {:ru "Период" :de "Zeitraum" :en "Period"}
   :ui/kpi-days {:ru "{n} дней" :de "{n} Tage" :en "{n} days"}
   :ui/kpi-graph {:ru "Граф" :de "Graph" :en "Graph"}
   :ui/kpi-all-graphs {:ru "Все графы" :de "Alle Graphen" :en "All graphs"}
   :ui/kpi-in-period {:ru "за {n} дней" :de "in {n} Tagen" :en "in the last {n} days"}
   :ui/kpi-tokens {:ru "Расход ИИ" :de "KI-Verbrauch" :en "AI usage"}
   :ui/kpi-tokens-today {:ru "Сегодня: {used} из {cap}" :de "Heute: {used} von {cap}" :en "Today: {used} of {cap}"}
   :ui/kpi-tokens-no-cap {:ru "Сегодня: {used}, дневного лимита нет" :de "Heute: {used}, kein Tageslimit" :en "Today: {used}, no daily cap"}
   :ui/kpi-tokens-server {:ru "По всему серверу: вызов ИИ не связан с графом" :de "Für den ganzen Server: ein KI-Aufruf gehört zu keinem Graphen" :en "Across the server: an AI call names no graph"}
   :ui/kpi-coverage {:ru "Просмотрено" :de "Geprüft" :en "Review coverage"}
   :ui/kpi-coverage-of {:ru "{reviewed} из {accepted} · не просмотрено {n}" :de "{reviewed} von {accepted} · {n} nicht geprüft" :en "{reviewed} of {accepted} · {n} not reviewed"}
   :ui/kpi-oldest {:ru "Дольше всех ждёт: {age}" :de "Wartet am längsten: {age}" :en "Waiting longest: {age}"}
   :ui/kpi-nothing {:ru "Пока нечего считать" :de "Noch nichts zu zählen" :en "Nothing to count yet"}
   :ui/kpi-reviews {:ru "Просмотры" :de "Prüfungen" :en "Reviews"}
   :ui/kpi-conversations {:ru "Открытые обсуждения" :de "Offene Diskussionen" :en "Open conversations"}
   :ui/kpi-conv-sub {:ru "открыто {opened} · решено {resolved}" :de "{opened} eröffnet · {resolved} gelöst" :en "{opened} opened · {resolved} resolved"}
   :ui/kpi-conv-median {:ru "Медиана до решения: {age}" :de "Median bis zur Lösung: {age}" :en "Median time to resolve: {age}"}
   :ui/kpi-conv-oldest {:ru "Старейшее открытое: {age}" :de "Älteste offene: {age}" :en "Oldest open: {age}"}
   :ui/kpi-new-nodes {:ru "Новые узлы" :de "Neue Knoten" :en "New nodes"}
   :ui/kpi-new-graphs {:ru "Новые графы" :de "Neue Graphen" :en "New graphs"}
   :ui/kpi-stale {:ru "Устаревший материал" :de "Veraltetes Material" :en "Stale material"}
   :ui/kpi-gaps {:ru "Вопросы без ответа в графе" :de "Fragen ohne Antwort im Graphen" :en "Questions the graph cannot answer"}
   :ui/kpi-status-ok {:ru "В норме" :de "Im Plan" :en "On track"}
   :ui/kpi-status-warn {:ru "Требует внимания" :de "Braucht Aufmerksamkeit" :en "Needs attention"}
   :ui/kpi-status-low {:ru "Плохо" :de "Kritisch" :en "Off track"}
   :ui/kpi-partial {:ru "Часть графов не учтена: сервер считал слишком долго. Выберите один граф, чтобы увидеть его целиком." :de "Einige Graphen fehlen: der Server brauchte zu lange. Wählen Sie einen Graphen, um ihn ganz zu sehen." :en "Some graphs were left out: the server took too long. Pick one graph to see it whole."}
   :ui/kpi-truncated {:ru "Учтены только первые {n} графов." :de "Nur die ersten {n} Graphen sind gezählt." :en "Only the first {n} graphs are counted."}
   :ui/kpi-trend {:ru "Тренд: {values}" :de "Verlauf: {values}" :en "Trend: {values}"}
   :ui/kpi-group-review {:ru "Просмотр" :de "Prüfung" :en "Review"}
   :ui/kpi-group-quality {:ru "Качество данных" :de "Datenqualität" :en "Data quality"}
   :ui/kpi-group-questions {:ru "Вопросы к графу" :de "Fragen an den Graphen" :en "Questions the graph must answer"}
   :ui/kpi-group-ai {:ru "ИИ" :de "KI" :en "AI"}
   :ui/kpi-group-people {:ru "Люди и системы" :de "Menschen und Systeme" :en "People and systems"}
   :ui/kpi-group-activity {:ru "Активность" :de "Aktivität" :en "Activity"}
   :ui/kpi-now {:ru "сейчас" :de "jetzt" :en "now"}
   :ui/kpi-review-lag {:ru "Время до просмотра" :de "Zeit bis zur Prüfung" :en "Review lag"}
   :ui/kpi-review-lag-sub {:ru "медиана: от добавления до просмотра" :de "Median: vom Hinzufügen bis zur Prüfung" :en "median from added to reviewed"}
   :ui/kpi-reopened {:ru "Снятые просмотры" :de "Wieder geöffnete Prüfungen" :en "Reopened reviews"}
   :ui/kpi-reopened-sub {:ru "просмотренные узлы, изменённые после" :de "geprüfte Knoten, danach geändert" :en "reviewed nodes changed afterwards"}
   :ui/kpi-conformance {:ru "Соответствие онтологии" :de "Konformität zur Ontologie" :en "Ontology conformance"}
   :ui/kpi-conformance-sub {:ru "{bad} из {n} проверенных не {bad|подходит|подходят|подходят} своему типу" :de "{bad} von {n} geprüften {bad|passt|passen} nicht zu {bad|seinem|ihrem} Typ" :en "{bad} of {n} checked {bad|does|do} not fit {bad|its|their} type"}
   :ui/kpi-conformance-capped {:ru "в большом графе проверены первые {n} узлов" :de "in einem großen Graphen die ersten {n} Knoten geprüft" :en "a big graph: its first {n} nodes checked"}
   :ui/kpi-link-gaps {:ru "Нехватка связей" :de "Fehlende Verknüpfungen" :en "Link-rule gaps"}
   :ui/kpi-link-gaps-sub {:ru "узлы, которым не хватает связей по правилу" :de "Knoten unter dem Minimum einer Verknüpfungsregel" :en "nodes short of a link rule's minimum"}
   :ui/kpi-link-gaps-skipped {:ru "не проверено больших графов: {n}" :de "{n} {n|großer Graph|große Graphen} nicht geprüft" :en "{n} big {n|graph|graphs} not checked"}
   :ui/kpi-orphans {:ru "Узлы без связей" :de "Knoten ohne Verknüpfung" :en "Orphans"}
   :ui/kpi-orphans-sub {:ru "из {n} {n|узла|узлов|узлов}" :de "von {n} Knoten" :en "of {n} {n|node|nodes}"}
   :ui/kpi-model {:ru "Проблемы онтологии" :de "Probleme der Ontologie" :en "Ontology check problems"}
   :ui/kpi-model-sub {:ru "в онтологиях с проблемами: {n}" :de "in {n} {n|Ontologie|Ontologien} mit Problemen" :en "in {n} {n|ontology|ontologies} with problems"}
   :ui/kpi-answered {:ru "Отвеченные вопросы" :de "Beantwortete Fragen" :en "Questions answered"}
   :ui/kpi-answered-sub {:ru "{a} из {n} без пробелов" :de "{a} von {n} ohne Lücke" :en "{a} of {n} without a gap"}
   :ui/kpi-acceptance {:ru "Предложения ассистента приняты" :de "Vorschläge des Assistenten angenommen" :en "Assistant's proposals accepted"}
   :ui/kpi-acceptance-sub {:ru "принято {a} · отклонено {r} · ждут {l}" :de "{a} angenommen · {r} abgelehnt · {l} offen" :en "{a} accepted · {r} refused · {l} left"}
   :ui/kpi-acceptance-source {:ru "Карточки в обсуждениях; карточки панели ассистента не записываются" :de "Karten in Diskussionen; Karten im Assistenten-Bereich werden nicht aufgezeichnet" :en "Cards in conversations; the assistant panel's cards are not recorded"}
   :ui/kpi-held {:ru "Отложенное как неуверенное" :de "Als unsicher zurückgehalten" :en "Held as unsure"}
   :ui/kpi-held-open {:ru "ещё открыто: {n}" :de "noch offen: {n}" :en "still open: {n}"}
   :ui/kpi-held-median {:ru "медиана до решения: {age}" :de "Median bis zur Entscheidung: {age}" :en "median to a decision: {age}"}
   :ui/kpi-contributors {:ru "Активные участники" :de "Aktive Mitwirkende" :en "Active contributors"}
   :ui/kpi-contributors-sub {:ru "авторов {a} · проверяющих {r}" :de "{a} {a|Autor|Autoren} · {r} Prüfende" :en "{a} {a|author|authors} · {r} {r|reviewer|reviewers}"}
   :ui/kpi-mix {:ru "Кто вносит изменения" :de "Wer ändert" :en "Authorship"}
   :ui/kpi-mix-sub {:ru "людьми — {p} из {n} {n|изменения|изменений|изменений}" :de "{p} von {n} {n|Änderung|Änderungen} von Menschen" :en "{p} of {n} {n|change|changes} by people"}
   :ui/kpi-mix-note {:ru "Принятое из предложений ассистента записано от имени принявшего" :de "Angenommene Vorschläge des Assistenten zählen für die Person, die sie annahm" :en "An accepted assistant proposal is written as the person who accepted it"}
   :ui/kpi-changesets {:ru "Ожидающие наборы изменений" :de "Offene Änderungssätze" :en "Pending changesets"}
   :ui/kpi-age-d {:ru "{n} дн." :de "{n} T." :en "{n} d"}
   :ui/kpi-age-h {:ru "{n} ч" :de "{n} Std." :en "{n} h"}
   :ui/kpi-age-m {:ru "{n} мин" :de "{n} Min." :en "{n} min"}
   ;; Home of tiles (loretile.home)
   :ui/home {:ru "Главная" :de "Startseite" :en "Home"}
   :ui/pin-to-home {:ru "На Главную" :de "Auf die Startseite" :en "Pin to Home"}
   :ui/pin-name {:ru "Название плитки" :de "Name der Kachel" :en "Tile name"}
   :ui/home-name-by {:ru "{type} по {field}" :de "{type} nach {field}" :en "{type} by {field}"}
   :ui/home-name-count {:ru "Число: {type}" :de "Anzahl: {type}" :en "Count of {type}"}
   :ui/home-name-query {:ru "Запрос" :de "Abfrage" :en "Query"}
   :ui/home-pinned {:ru "Добавлено на Главную" :de "Auf der Startseite" :en "Pinned to Home"}
   :ui/home-pin-failed {:ru "Не добавлено на Главную: {why} {error}" :de "Nicht auf der Startseite: {why} {error}" :en "Not pinned to Home: {why} {error}"}
   :ui/home-kind-my-tasks {:ru "Мои задачи" :de "Meine Aufgaben" :en "My tasks"}
   :ui/home-kind-mentions {:ru "Упоминания" :de "Erwähnungen" :en "Mentions"}
   :ui/home-kind-not-reviewed {:ru "Не просмотрено" :de "Nicht geprüft" :en "Not reviewed"}
   :ui/home-kind-watches {:ru "Наблюдения" :de "Beobachtungen" :en "Watches"}
   :ui/home-show-all {:ru "Показать все ({n})" :de "Alle zeigen ({n})" :en "Show all ({n})"}
   :ui/home-bar-other {:ru "Другие ({n})" :de "Andere ({n})" :en "Other ({n})"}
   :ui/home-loading {:ru "Загрузка…" :de "Wird geladen…" :en "Loading…"}
   :ui/home-error {:ru "Не загрузилось: {why}" :de "Nicht geladen: {why}" :en "Did not load: {why}"}
   :ui/home-no-access {:ru "Нет доступа" :de "Kein Zugriff" :en "No access"}
   :ui/home-deleted {:ru "Граф удалён" :de "Graph gelöscht" :en "Graph deleted"}
   :ui/home-needs-fix {:ru "Нужно исправить" :de "Muss korrigiert werden" :en "Needs a fix"}
   :ui/home-open-map {:ru "Открыть на карте" :de "Auf der Karte öffnen" :en "Open on the map"}
   :ui/home-rename {:ru "Переименовать" :de "Umbenennen" :en "Rename"}
   :ui/home-edit-query {:ru "Изменить запрос" :de "Abfrage bearbeiten" :en "Edit query"}
   :ui/home-undo {:ru "Отменить изменение запроса" :de "Abfrageänderung rückgängig" :en "Undo the query change"}
   :ui/home-show-number {:ru "Показать числом" :de "Als Zahl zeigen" :en "Show as a number"}
   :ui/home-show-list {:ru "Показать списком" :de "Als Liste zeigen" :en "Show as a list"}
   :ui/home-show-table {:ru "Показать таблицей" :de "Als Tabelle zeigen" :en "Show as a table"}
   :ui/home-show-bar {:ru "Показать столбцами" :de "Als Balken zeigen" :en "Show as bars"}
   :ui/home-show-map {:ru "Показать картой" :de "Als Karte zeigen" :en "Show as a map"}
   :ui/home-small {:ru "Узкая" :de "Schmal" :en "Small"}
   :ui/home-wide {:ru "Широкая" :de "Breit" :en "Wide"}
   :ui/home-move {:ru "Переместить" :de "Verschieben" :en "Move"}
   :ui/home-move-hint {:ru "Стрелки перемещают плитку, Enter — готово" :de "Pfeiltasten verschieben die Kachel, Enter beendet" :en "Arrow keys move the tile, Enter when done"}
   :ui/home-remove {:ru "Убрать с Главной" :de "Von der Startseite entfernen" :en "Remove"}
   :ui/home-since-seen {:ru "Пришло и ушло с тех пор, как вы смотрели" :de "Dazugekommen und weggefallen seit Ihrem letzten Blick" :en "Came and went since you last looked"}
   :ui/home-examples {:ru "Из примеров" :de "Aus den Beispielen" :en "From the examples"}
   :ui/home-examples-none {:ru "Нет примеров для ваших графов" :de "Keine Beispiele für Ihre Graphen" :en "No examples fit your graphs"}
   :ui/home-ask {:ru "Спросить ассистента" :de "Den Assistenten fragen" :en "Ask the assistant"}
   :ui/home-pin-hint {:ru "Вид, запрос или фильтр добавляется кнопкой «На Главную» на карте." :de "Eine Ansicht, Abfrage oder einen Filter legt „Auf die Startseite“ auf der Karte ab." :en "Pin a view, a query or a filter from the map with «Pin to Home»."}
   :ui/home-add {:ru "Добавить плитку" :de "Kachel hinzufügen" :en "Add a tile"}
   :ui/home-empty {:ru "Плиток нет — добавьте кнопкой «+»." :de "Keine Kacheln — fügen Sie mit „+“ eine hinzu." :en "No tiles — add one with «+»."}
   :ui/home-add-to {:ru "Добавить на Главную" :de "Zur Startseite hinzufügen" :en "Add to Home"}
   :ui/home-add-watch {:ru "Добавить и следить" :de "Hinzufügen und beobachten" :en "Add and watch"}
   :ui/save {:ru "Сохранить" :de "Speichern" :en "Save"}
   :ui/saved {:ru "Сохранено" :de "Gespeichert" :en "Saved"}
   :ui/edit {:ru "Изменить" :de "Bearbeiten" :en "Edit"}
   ;; --- several graphs side by side ---
   :ui/graphs {:ru "Графы" :de "Graphen" :en "Graphs"}
   ;; the open graph named in the top bar, its kind as a tag (2026-12-04)
   :ui/kind-ontology {:ru "онтология" :de "Ontologie" :en "ontology"}
   :ui/kind-data {:ru "данные · {o}" :de "Daten · {o}" :en "data · {o}"}
   :ui/kind-ico-onto {:ru "Онтология" :de "Ontologie" :en "Ontology"}
   :ui/kind-ico-data {:ru "Граф данных" :de "Datengraph" :en "Data graph"}
   :ui/n-fields-1 {:ru "{n} поле" :de "{n} Feld" :en "{n} field"}
   :ui/reset-layout {:ru "Вернуть исходную раскладку" :de "Layout zurücksetzen" :en "Reset layout"}
   :ui/layout-reset {:ru "Раскладка сброшена" :de "Layout zurückgesetzt" :en "Layout reset"}
   :ui/ground-untyped {:ru "Без типа" :de "Ohne Typ" :en "Untyped"}
   :ui/ground-other {:ru "Другие типы" :de "Weitere Typen" :en "Other types"}
   :ui/n-nodes-1 {:ru "{n} узел" :de "{n} Knoten" :en "{n} node"}
   :ui/n-nodes-2 {:ru "{n} узла" :de "{n} Knoten" :en "{n} nodes"}
   :ui/n-nodes-5 {:ru "{n} узлов" :de "{n} Knoten" :en "{n} nodes"}
   :ui/palette {:ru "Цвета типов" :de "Farben der Typen" :en "Colours of types"}
   :ui/palette-lead {:ru "Палитра для типов без своего цвета — здесь и во всех графах данных на этой онтологии." :de "Die Palette für Typen ohne eigene Farbe — hier und in allen Datengraphen auf dieser Ontologie." :en "The palette for types without a colour of their own — here and in every data graph on this ontology."}
   :ui/palette-calm {:ru "Спокойная" :de "Ruhig" :en "Calm"}
   :ui/palette-vivid {:ru "Яркая" :de "Kräftig" :en "Vivid"}
   :ui/palette-earth {:ru "Земля" :de "Erde" :en "Earth"}
   :ui/palette-ocean {:ru "Океан" :de "Ozean" :en "Ocean"}
   :ui/palette-colour-blind {:ru "Для дальтоников" :de "Farbenblind-sicher" :en "Colour-blind safe"}
   :ui/n-fields-2 {:ru "{n} поля" :de "{n} Felder" :en "{n} fields"}
   :ui/n-fields-5 {:ru "{n} полей" :de "{n} Felder" :en "{n} fields"}
   :ui/all-graphs {:ru "Все графы…" :de "Alle Graphen…" :en "All graphs…"}
   :ui/recent {:ru "Недавние" :de "Zuletzt" :en "Recent"}
   :ui/to-data {:ru "Заполнить: {title} →" :de "Ausfüllen: {title} →" :en "Fill in: {title} →"}
   :ui/example {:ru "пример" :de "Beispiel" :en "example"}
   :ui/delete-forever {:ru "Удалить навсегда" :de "Endgültig löschen" :en "Delete for good"}
   :ui/help {:ru "Справка" :de "Hilfe" :en "Help"}
   :ui/palette-actions {:ru "Действия" :de "Aktionen" :en "Actions"}
   ;; 7. downloads in plain words (novice walk 2026-12-05)
   :ui/export-copy-personal {:ru "Скачать копию (без персональных данных)" :de "Kopie herunterladen (ohne personenbezogene Daten)" :en "Download a copy (without personal data)"}
   :ui/export-copy {:ru "Скачать копию (можно загрузить обратно)" :de "Kopie herunterladen (lässt sich wieder laden)" :en "Download a copy (can be loaded back)"}
   :ui/export-text {:ru "Скачать текстом (Markdown)" :de "Als Text herunterladen (Markdown)" :en "Download as text (Markdown)"}
   :ui/export-rdf {:ru "Для других программ (RDF/Turtle)" :de "Für andere Programme (RDF/Turtle)" :en "For other programs (RDF/Turtle)"}
   :ui/graph-nodes {:ru "узлов: {n}" :de "Knoten: {n}" :en "nodes: {n}"}
   :ui/graph-changed {:ru "изменён {d}" :de "geändert {d}" :en "changed {d}"}
   :ui/more {:ru "Ещё" :de "Mehr" :en "More"}
   :ui/first-visit-lead {:ru "Графов пока нет — начните свой." :de "Noch keine Graphen — legen Sie Ihren ersten an." :en "No graphs yet — start your own."}
   :ui/new-graph {:ru "Новый граф" :de "Neuer Graph" :en "New graph"}
   ;; the ontology as its own graph (wiki/Ontology-Graph.md)
   ;; graphs and ontologies managed in their own views (2026-11-19)
   ;; node properties and the ontology edited on its map (wiki/Property-Graph.md)
   ;; one set of graphs, each with an ontology (2026-11-19)
   :ui/new-type-heading {:ru "Новый тип" :de "Neuer Typ" :en "New type"}
   :ui/type-name-placeholder {:ru "Название типа — например, «процесс»" :de "Name des Typs — z. B. «Prozess»" :en "Type name — e.g. «process»"}
   :ui/type-def-placeholder {:ru "Что это такое — одно предложение" :de "Was das ist — ein Satz" :en "What it is — one sentence"}
   :ui/type-word {:ru "Тип" :de "Typ" :en "Type"}
   :ui/new-node-heading {:ru "Новый узел" :de "Neuer Knoten" :en "New node"}
   :ui/node-name-placeholder {:ru "Название" :de "Name" :en "Name"}
   :ui/node-def-placeholder {:ru "Описание" :de "Beschreibung" :en "Description"}
   :ui/node-word {:ru "Узел" :de "Knoten" :en "Node"}
   :ui/empty-onto-title {:ru "Онтология — какие бывают вещи и как они связаны" :de "Eine Ontologie — welche Dinge es gibt und wie sie zusammenhängen" :en "An ontology — the kinds of things and how they relate"}
   :ui/empty-onto-text {:ru "Добавьте типы — «процесс», «роль», «система»; потом соедините их: линия между двумя типами станет связью, которую графы на этой онтологии проводят между их узлами." :de "Fügen Sie Typen hinzu — «Prozess», «Rolle», «System»; verbinden Sie sie dann: eine Linie zwischen zwei Typen wird eine Verknüpfung, die Graphen auf dieser Ontologie zwischen ihren Knoten ziehen." :en "Add types — «process», «role», «system»; then connect them: a line between two types becomes a link the graphs on this ontology can draw between their nodes."}
   :ui/empty-graph-title {:ru "Пустой граф" :de "Ein leerer Graph" :en "An empty graph"}
   :ui/empty-graph-text {:ru "Добавьте узел — его тип берётся из онтологии графа; или отдайте документ ассистенту — он предложит узлы и связи карточками." :de "Fügen Sie einen Knoten hinzu — sein Typ kommt aus der Ontologie des Graphen; oder geben Sie dem Assistenten ein Dokument." :en "Add a node — its type comes from the graph's ontology; or give the assistant a document and it proposes nodes and links as cards."}
   :ui/ontology-graph-hint {:ru "Этот граф — онтология: каждый узел здесь — тип, а линия между двумя типами — связь, которую графы на этой онтологии могут проводить между их узлами." :de "Dieser Graph ist eine Ontologie: jeder Knoten hier ist ein Typ, eine Linie zwischen zwei Typen eine Verknüpfung, die Graphen auf dieser Ontologie zwischen ihren Knoten ziehen können." :en "This graph is an ontology: each node here is a type, and a line between two types is a link the graphs on this ontology can draw between their nodes."}
   :ui/create {:ru "Создать" :de "Erstellen" :en "Create"}
   :ui/ontology-types-builtin {:ru "Типы и связи (встроенная)" :de "Typen und Beziehungen (eingebaut)" :en "Types and relations (built in)"}
   :ui/graph-props {:ru "Граф" :de "Graph" :en "Graph"}
   :ui/color-scheme {:ru "цветовая схема карты" :de "Farbschema der Karte" :en "map colour scheme"}
   :ui/scheme-default {:ru "обычная" :de "Standard" :en "default"}
   :ui/scheme-blueprint {:ru "чертёж" :de "Blaupause" :en "blueprint"}
   :ui/scheme-warm {:ru "тёплая" :de "warm" :en "warm"}
   :ui/properties {:ru "Свойства" :de "Eigenschaften" :en "Properties"}
   ;; what heads a typed node's values: its type's fields, never «properties» — those are the type's own facts
   :ui/fields {:ru "Поля" :de "Felder" :en "Fields"}
   :ui/prop-key {:ru "свойство" :de "Eigenschaft" :en "property"}
   :ui/prop-value {:ru "значение" :de "Wert" :en "value"}
   ;; under an entry's fields: what its type says of itself in the ontology (#25); the type's name is never inflected
   :ui/type-props {:ru "Свойства типа «{type}»" :de "Eigenschaften des Typs „{type}“" :en "Properties of {type}"}
   :ui/type-props-same {:ru "Одни и те же у всех узлов этого типа." :de "Für alle Knoten dieses Typs gleich." :en "The same for every node of this type."}
   :ui/type-props-change {:ru "Изменить в онтологии" :de "In der Ontologie ändern" :en "Change in the ontology"}
   :ui/link-min {:ru "Сколько таких связей узел исходного типа должен иметь к узлам целевого (не меньше)" :de "Wie viele solche Verknüpfungen ein Knoten des Quelltyps zu Knoten des Zieltyps mindestens hat" :en "How many such links a node of the from type has to nodes of the to type, at least"}
   :ui/link-max {:ru "Сколько таких связей узел исходного типа может иметь к узлам целевого (не больше)" :de "Wie viele solche Verknüpfungen ein Knoten des Quelltyps zu Knoten des Zieltyps höchstens hat" :en "How many such links a node of the from type has to nodes of the to type, at most"}
   :ui/link-gaps {:ru "Не хватает связей" :de "Fehlende Verbindungen" :en "Missing links"}
   :ui/error-edge-misfit {:ru "Не сохранено: свойства связи не подходят под её поля ({n}) — {detail}" :de "Nicht gespeichert: Eigenschaften der Verbindung passen nicht zu ihren Feldern ({n}) — {detail}" :en "Not saved: a link's properties do not fit its fields ({n}) — {detail}"}
   :ui/error-too-many-links {:ru "Не сохранено: у {node} не больше {max} {max|связи|связей|связей} «{relation}» к типу {type}" :de "Nicht gespeichert: {node} hat höchstens {max} {max|Verbindung|Verbindungen} «{relation}» zum Typ {type}" :en "Not saved: {node} has at most {max} «{relation}» {max|link|links} to type {type}"}
   :ui/field-unset {:ru "— не задано —" :de "— nicht gesetzt —" :en "— not set —"}
   :ui/field-yes {:ru "да" :de "ja" :en "yes"}
   :ui/field-no {:ru "нет" :de "nein" :en "no"}
   :ui/fields-stray {:ru "Нет в типе" :de "Nicht im Typ" :en "Not in the type"}
   :ui/fields-stray-hint {:ru "Тип не объявляет эти свойства. Правки других полей их не трогают; удалите их — или добавьте поле в онтологию." :de "Der Typ deklariert diese Eigenschaften nicht. Änderungen anderer Felder lassen sie stehen; entfernen Sie sie — oder nehmen Sie das Feld in die Ontologie auf." :en "The type does not declare these properties. Edits to other fields leave them be; remove them — or add the field to the ontology."}
   :ui/decl-k-search {:ru "поиск" :de "Suche" :en "search"}
   :ui/decl-k-implements {:ru "реализует интерфейс" :de "implementiert die Schnittstelle" :en "implements the interface"}
   :ui/decl-k-kinds {:ru "что можно назвать (type, interface)" :de "was genannt werden darf (type, interface)" :en "what it may name (type, interface)"}
   :ui/decl-k-personal {:ru "персональные данные (в хранилище)" :de "personenbezogene Daten (im Tresor)" :en "personal data (in the vault)"}
   :ui/decl-k-retention {:ru "срок хранения (erasable, P10Y)" :de "Aufbewahrung (erasable, P10Y)" :en "kept for (erasable, P10Y)"}
   :ui/decl-k-written-by {:ru "пишет только система" :de "schreibt nur das System" :en "written only by the system"}
   :ui/decl-search-words {:ru "по словам" :de "nach Wörtern" :en "by its words"}
   :ui/decl-search-meaning {:ru "по смыслу (и по словам)" :de "nach Bedeutung (und Wörtern)" :en "by meaning (and words)"}
   :ui/decl-search-none {:ru "не искать" :de "nicht suchen" :en "not searched"}
   :ui/field-required {:ru "обязательное" :de "Pflichtfeld" :en "required"}
   ;; a typed field's rules in words: its ⓘ (fields/about) and the line under it as one types (fields/check)
   :ui/field-about {:ru "Что вводить в «{name}»" :de "Was in „{name}“ gehört" :en "What “{name}” takes"}
   :ui/fc-required {:ru "обязательное поле" :de "Pflichtfeld — nicht leer lassen" :en "required — cannot be empty"}
   :ui/fc-number {:ru "нужно число" :de "eine Zahl, bitte" :en "a number, please"}
   :ui/fc-integer {:ru "целое число" :de "eine ganze Zahl" :en "a whole number"}
   :ui/fc-at-least {:ru "не меньше {n}" :de "mindestens {n}" :en "at least {n}"}
   :ui/fc-at-most {:ru "не больше {n}" :de "höchstens {n}" :en "at most {n}"}
   :ui/fc-more-1 {:ru "ещё {n} символ" :de "noch {n} Zeichen" :en "{n} more character"}
   :ui/fc-more-2 {:ru "ещё {n} символа" :de "noch {n} Zeichen" :en "{n} more characters"}
   :ui/fc-more-5 {:ru "ещё {n} символов" :de "noch {n} Zeichen" :en "{n} more characters"}
   :ui/fc-char-1 {:ru "символа" :de "Zeichen" :en "character"}
   :ui/fc-char-n {:ru "символов" :de "Zeichen" :en "characters"}
   :ui/fc-item-1 {:ru "элемента" :de "Element" :en "item"}
   :ui/fc-item-n {:ru "элементов" :de "Elemente" :en "items"}
   :ui/fc-range {:ru "от {min} до {max}" :de "von {min} bis {max}" :en "from {min} to {max}"}
   :ui/fc-from {:ru "от {min}" :de "mindestens {min}" :en "at least {min}"}
   :ui/fc-to {:ru "до {max}" :de "höchstens {max}" :en "at most {max}"}
   :ui/fc-format {:ru "не подходит под формат {f}" :de "passt nicht zum Format {f}" :en "does not match the format {f}"}
   :ui/fc-example {:ru "например: {v}" :de "zum Beispiel: {v}" :en "for example: {v}"}
   :ui/fc-pattern {:ru "формат:" :de "Format:" :en "format:"}
   :ui/fc-items-of {:ru "элементы: {base}" :de "Elemente: {base}" :en "items: {base}"}
   :ui/fc-distinct {:ru "без повторов" :de "ohne Wiederholungen" :en "no repeats"}
   :ui/fc-one-of {:ru "одно из: {vs}" :de "eines von: {vs}" :en "one of: {vs}"}
   :ui/fc-type-ref {:ru "назовите тип онтологии, один из: {vs}" :de "nenne einen Typ der Ontologie, einen von: {vs}" :en "name a type of the ontology, one of: {vs}"}
   ;; why a value does not fit, by typing's rule codes (fields/why-text) — never malli's English
   :ui/fc-unknown-field {:ru "такого поля нет в типе" :de "kein Feld dieses Typs" :en "not a field of this type"}
   :ui/fc-kind {:ru "нужно значение типа «{base}»" :de "erwartet: {base}" :en "expected: {base}"}
   :ui/fc-no-repeats {:ru "значения не должны повторяться" :de "Werte dürfen sich nicht wiederholen" :en "values must not repeat"}
   :ui/fc-invalid {:ru "значение не подходит" :de "der Wert passt nicht" :en "the value does not fit"}
   ;; the JSON tree's draft row: a new key or item, written once committed
   :ui/json-draft-add {:ru "Добавить" :de "Hinzufügen" :en "Add"}
   :ui/json-key-needed {:ru "нужен ключ" :de "ein Schlüssel fehlt" :en "a key is needed"}
   :ui/json-draft-refused {:ru "не сохранено: это значение не подходит" :de "nicht gespeichert: dieser Wert passt nicht" :en "not saved: this value does not fit"}
   ;; an ontology graph's declarations, edited (fields/decls)
   :ui/decl-fields {:ru "Поля типа" :de "Felder des Typs" :en "The type's fields"}
   :ui/decl-none {:ru "Полей пока нет." :de "Noch keine Felder." :en "No fields yet."}
   :ui/decl-name {:ru "имя поля" :de "Feldname" :en "field name"}
   :ui/decl-type {:ru "формат значения" :de "Werteformat" :en "value format"}
   ;; an ontology graph's three kinds (store/profile-of; fold says them in English, for agents)
   :ui/ontokind-type {:ru "Тип" :de "Typ" :en "Type"}
   :ui/ontokind-interface {:ru "Интерфейс" :de "Schnittstelle" :en "Interface"}
   :ui/ontokind-value-type {:ru "Формат значения" :de "Werteformat" :en "Value format"}
   :ui/decl-needs-type {:ru "Поле объявляется своим типом значения — выберите его" :de "Ein Feld wird durch seinen Werttyp deklariert — wählen Sie einen" :en "A field is declared by its value type — choose one"}
   :ui/decl-inherited {:ru "— как унаследовано —" :de "— wie geerbt —" :en "— as inherited —"}
   :ui/decl-value-types {:ru "Форматы значений" :de "Werteformate" :en "Value formats"}
   :ui/decl-enum {:ru "допустимые значения через запятую" :de "erlaubte Werte, durch Kommas getrennt" :en "allowed values, comma-separated"}
   :ui/decl-label {:ru "подпись для «{v}»" :de "Beschriftung für „{v}“" :en "label for “{v}”"}
   :ui/decl-items {:ru "элементы" :de "Elemente" :en "items"}
   :ui/decl-values {:ru "значения" :de "Werte" :en "values"}
   :ui/decl-nested {:ru "вложенные поля: {names}" :de "verschachtelte Felder: {names}" :en "nested fields: {names}"}
   :ui/decl-length {:ru "длина" :de "Länge" :en "length"}
   :ui/decl-range {:ru "значение" :de "Wert" :en "value"}
   :ui/decl-count {:ru "элементов" :de "Elemente" :en "items"}
   :ui/decl-min {:ru "не меньше" :de "mindestens" :en "at least"}
   :ui/decl-max {:ru "не больше" :de "höchstens" :en "at most"}
   :ui/decl-pattern {:ru "шаблон (регулярное выражение)" :de "Muster (regulärer Ausdruck)" :en "pattern (regular expression)"}
   :ui/decl-pattern-cap {:ru "шаблон" :de "Muster" :en "pattern"}
   :ui/decl-example-cap {:ru "пример" :de "Beispiel" :en "example"}
   :ui/decl-description-ph {:ru "что значит это поле" :de "was dieses Feld bedeutet" :en "what this field means"}
   :ui/decl-description {:ru "описание" :de "Beschreibung" :en "description"}
   :ui/decl-example {:ru "пример значения" :de "Beispielwert" :en "example value"}
   :ui/decl-more {:ru "ещё…" :de "mehr…" :en "more…"}
   :ui/decl-add {:ru "Добавить поле" :de "Feld hinzufügen" :en "Add a field"}
   ;; a declaration's keys in the tree's key column (fields/decl-key-words), beside the words above
   :ui/decl-k-nullable {:ru "может быть пустым" :de "darf leer sein" :en "may be empty"}
   :ui/decl-k-enum {:ru "допустимые значения" :de "erlaubte Werte" :en "allowed values"}
   :ui/decl-k-labels {:ru "подписи значений" :de "Beschriftungen der Werte" :en "value labels"}
   :ui/decl-k-fields {:ru "вложенные поля" :de "verschachtelte Felder" :en "nested fields"}
   :ui/decl-k-distinct {:ru "без повторов" :de "ohne Wiederholungen" :en "no repeats"}
   :ui/decl-name-taken {:ru "Поле «{name}» уже есть" :de "Das Feld „{name}“ gibt es schon" :en "There is already a field “{name}”"}
   :ui/decl-from-interfaces {:ru "Из интерфейсов: {fields}" :de "Aus Schnittstellen: {fields}" :en "From interfaces: {fields}"}
   :ui/decl-identity {:ru "Уникальное поле (ключ)" :de "Eindeutiges Feld (Schlüssel)" :en "Unique field (key)"}
   :ui/decl-identity-none {:ru "— нет —" :de "— keiner —" :en "— none —"}
   :ui/decl-identity-hint {:ru "Поле, значение которого называет ровно один узел типа. Ключевое поле обязательно: выбранное становится обязательным и не пустым" :de "Das Feld, dessen Wert genau einen Knoten des Typs benennt. Ein Schlüsselfeld ist Pflicht: das gewählte wird zum Pflichtfeld, nie leer" :en "The field whose value names exactly one node of the type. A key field is required: the one chosen becomes required and never empty"}
   :ui/base-text {:ru "текст" :de "Text" :en "text"}
   :ui/base-integer {:ru "целое число" :de "Ganzzahl" :en "integer"}
   :ui/base-number {:ru "число" :de "Zahl" :en "number"}
   :ui/base-boolean {:ru "да / нет" :de "ja / nein" :en "yes / no"}
   :ui/base-date-time {:ru "дата и время" :de "Datum und Uhrzeit" :en "date and time"}
   :ui/base-list {:ru "список" :de "Liste" :en "list"}
   :ui/base-map {:ru "объект" :de "Objekt" :en "object"}
   :ui/base-type-ref {:ru "ссылка на тип" :de "Verweis auf einen Typ" :en "reference to a type"}
   :ui/json-kind {:ru "Вид значения" :de "Art des Werts" :en "Kind of value"}
   :ui/json-kind-text {:ru "текст" :de "Text" :en "text"}
   :ui/json-kind-number {:ru "число" :de "Zahl" :en "number"}
   :ui/json-kind-yes-no {:ru "да / нет" :de "ja / nein" :en "yes / no"}
   :ui/json-kind-empty {:ru "пусто" :de "leer" :en "empty"}
   :ui/json-kind-object {:ru "объект" :de "Objekt" :en "object"}
   :ui/json-kind-list {:ru "список" :de "Liste" :en "list"}
   :ui/json-key {:ru "ключ" :de "Schlüssel" :en "key"}
   :ui/json-none {:ru "пусто" :de "leer" :en "empty"}
   :ui/json-items {:ru "элементов: {n}" :de "Einträge: {n}" :en "items: {n}"}
   :ui/json-open {:ru "Раскрыть" :de "Aufklappen" :en "Open"}
   :ui/json-close {:ru "Свернуть" :de "Zuklappen" :en "Fold"}
   :ui/json-up {:ru "Выше" :de "Nach oben" :en "Move up"}
   :ui/json-down {:ru "Ниже" :de "Nach unten" :en "Move down"}
   :ui/json-add-key {:ru "добавить ключ" :de "Schlüssel hinzufügen" :en "add key"}
   :ui/json-other-key {:ru "другой ключ…" :de "anderer Schlüssel…" :en "another key…"}
   :ui/json-add-item {:ru "добавить элемент" :de "Eintrag hinzufügen" :en "add item"}
   :ui/json-duplicate {:ru "Дублировать" :de "Duplizieren" :en "Duplicate"}
   :ui/json-more {:ru "Переместить, дублировать" :de "Verschieben, duplizieren" :en "Move, duplicate"}
   :ui/json-edit {:ru "Нажмите, чтобы изменить" :de "Zum Ändern klicken" :en "Click to edit"}
   :ui/json-flip {:ru "Нажмите, чтобы переключить" :de "Zum Umschalten klicken" :en "Click to flip"}
   :ui/json-in-text {:ru "JSON в тексте" :de "JSON im Text" :en "JSON in text"}
   :ui/json-in-text-hint {:ru "Это текст, в котором записан JSON: правки сохраняются текстом" :de "Ein Text, der JSON enthält: Änderungen werden als Text gespeichert" :en "A text holding JSON: edits are stored as text"}
   :ui/json-make-object {:ru "Сделать объектом" :de "Zum Objekt machen" :en "Make it an object"}
   :ui/json-make-list {:ru "Сделать списком" :de "Zur Liste machen" :en "Make it a list"}
   :ui/json-key-taken {:ru "Ключ «{key}» уже есть" :de "Den Schlüssel „{key}“ gibt es schon" :en "The key «{key}» is already there"}
   :ui/json-as-text {:ru "Показать как JSON" :de "Als JSON zeigen" :en "Show as JSON"}
   :ui/json-as-tree {:ru "Показать как дерево" :de "Als Baum zeigen" :en "Show as a tree"}
   :ui/vt-head {:ru "Формат значения" :de "Werteformat" :en "Value format"}
   :ui/vt-base {:ru "Основа" :de "Basis" :en "Base"}
   :ui/prop-json-bad {:ru "Это не JSON — не сохранено: {why}" :de "Das ist kein JSON — nicht gespeichert: {why}" :en "This is not JSON — not stored: {why}"}
   :ui/field-from {:ru "Объявлено в: {origin}" :de "Deklariert in: {origin}" :en "Declared in: {origin}"}
   :ui/cq-checked-in-graphs {:ru "проверяется в графах на этой онтологии" :de "wird in den Graphen auf dieser Ontologie geprüft" :en "checked in the graphs on this ontology"}
   :ui/cq-inherited {:ru "из онтологии" :de "aus der Ontologie" :en "from the ontology"}
   :ui/migration-heading {:ru "Новая версия онтологии ждёт" :de "Eine neue Version der Ontologie wartet" :en "A new version of the ontology is waiting"}
   :ui/migration-lead {:ru "В новой версии «{onto}» нет того, чем пользуются данные этого графа. Выберите, чем это станет, — граф перейдёт на новую версию одним изменением." :de "Der neuen Version von „{onto}“ fehlt, was die Daten dieses Graphen verwenden. Wählen Sie, was daraus wird — der Graph wechselt in einer Änderung." :en "The new version of «{onto}» lacks what this graph's data uses. Choose what it becomes — the graph moves over in one change."}
   :ui/migration-type {:ru "тип «{type}» — узлов: {n} → станет" :de "Typ „{type}“ — Knoten: {n} → wird" :en "type «{type}» — {n} {n|node|nodes} → becomes"}
   :ui/migration-relation {:ru "связь «{rel}» — связей: {n} → станет" :de "Beziehung „{rel}“ — Verknüpfungen: {n} → wird" :en "relation «{rel}» — {n} {n|link|links} → becomes"}
   :ui/migration-remove-links {:ru "удалить эти связи" :de "diese Verknüpfungen entfernen" :en "remove these links"}
   :ui/migration-go {:ru "Перейти на новую версию" :de "Zur neuen Version wechseln" :en "Move to the new version"}
   :ui/migration-done {:ru "Граф на новой версии онтологии" :de "Der Graph ist auf der neuen Version" :en "The graph is on the new version"}
   :ui/prop-filter-any {:ru "— любое значение —" :de "— jeder Wert —" :en "— any value —"}
   :ui/prop-filter-clear {:ru "Сбросить" :de "Zurücksetzen" :en "Clear"}
   :ui/filter-from {:ru "от" :de "von" :en "from"}
   :ui/filter-to {:ru "до" :de "bis" :en "to"}
   :ui/filter-yes {:ru "да" :de "ja" :en "yes"}
   :ui/filter-no {:ru "нет" :de "nein" :en "no"}
   :ui/filter-windowed {:ru "Фильтр видит только загруженную часть графа." :de "Der Filter sieht nur den geladenen Teil des Graphen." :en "The filter sees only the loaded part of the graph."}
   :ui/map-prop {:ru "свойство под названием на карте" :de "Eigenschaft unter dem Namen auf der Karte" :en "property shown under titles on the map"}
   :ui/map-prop-none {:ru "— не показывать —" :de "— keine —" :en "— none —"}
   :ui/undo {:ru "Отменить последнее изменение" :de "Letzte Änderung rückgängig" :en "Undo the last change"}
   :ui/redo {:ru "Вернуть отменённое" :de "Wiederherstellen" :en "Redo"}
   :ui/undone {:ru "Отменено" :de "Rückgängig gemacht" :en "Undone"}
   :ui/redone {:ru "Возвращено" :de "Wiederhergestellt" :en "Redone"}
   :ui/nothing-to-undo {:ru "Нечего отменять" :de "Nichts rückgängig zu machen" :en "Nothing to undo"}
   :ui/nothing-to-redo {:ru "Нечего возвращать" :de "Nichts wiederherzustellen" :en "Nothing to redo"}
   :ui/edited {:ru "Изменено" :de "Geändert" :en "Changed"}
   :ui/undo-short {:ru "Отменить" :de "Rückgängig" :en "Undo"}
   :ui/redo-short {:ru "Вернуть" :de "Wiederherstellen" :en "Redo"}
   :ui/retry {:ru "Повторить" :de "Erneut versuchen" :en "Retry"}
   :ui/unsaved {:ru "не сохранено" :de "nicht gespeichert" :en "not saved"}
   :ui/discard {:ru "Не сохранять" :de "Verwerfen" :en "Discard"}
   :ui/needs-server {:ru "Loretile работает со своим сервером: эту страницу должен отдавать он (Docker-образ ghcr.io/smogstate/loretile)." :de "Loretile läuft mit seinem Server: Diese Seite muss von ihm ausgeliefert werden (Docker-Image ghcr.io/smogstate/loretile)." :en "Loretile runs with its server: this page has to be served by it (the Docker image ghcr.io/smogstate/loretile)."}
   :ui/server-graphs-loading {:ru "Загружаю список…" :de "Lade die Liste…" :en "Loading the list…"}
   :ui/server-graphs-offline {:ru "Список может быть не самым свежим." :de "Die Liste ist womöglich nicht aktuell." :en "This list may be out of date."}
   :ui/open {:ru "Открыть" :de "Öffnen" :en "Open"}
   :ui/peer-nodes-1 {:ru "новый узел" :de "neuer Knoten" :en "new node"}
   :ui/peer-nodes-2 {:ru "новых узла" :de "neue Knoten" :en "new nodes"}
   :ui/peer-nodes-5 {:ru "новых узлов" :de "neue Knoten" :en "new nodes"}
   :ui/peer-links-1 {:ru "новая связь" :de "neue Verbindung" :en "new link"}
   :ui/peer-links-2 {:ru "новые связи" :de "neue Verbindungen" :en "new links"}
   :ui/peer-links-5 {:ru "новых связей" :de "neue Verbindungen" :en "new links"}
   :ui/peer-props-1 {:ru "свойство изменено" :de "Eigenschaft geändert" :en "property changed"}
   :ui/peer-props-2 {:ru "свойства изменены" :de "Eigenschaften geändert" :en "properties changed"}
   :ui/peer-props-5 {:ru "свойств изменено" :de "Eigenschaften geändert" :en "properties changed"}
   :ui/peer-removed-1 {:ru "удаление" :de "Entfernung" :en "removal"}
   :ui/peer-removed-2 {:ru "удаления" :de "Entfernungen" :en "removals"}
   :ui/peer-removed-5 {:ru "удалений" :de "Entfernungen" :en "removals"}
   :ui/prop-icon {:ru "значок" :de "Symbol" :en "icon"}
   :ui/icon-none {:ru "без значка" :de "ohne Symbol" :en "no icon"}
   :ui/style-reset {:ru "вернуть унаследованный" :de "auf geerbt zurücksetzen" :en "back to inherited"}
   :ui/type-styles {:ru "Вид типов в этом графе" :de "Aussehen der Typen in diesem Graphen" :en "How types look in this graph"}
   :ui/rel-delete-confirm {:ru "Удалить связь «{label}» целиком — все такие связи в онтологии?" :de "Die Verknüpfung «{label}» ganz löschen — alle solchen Verknüpfungen in der Ontologie?" :en "Delete the link «{label}» entirely — all such links in the ontology?"}
   :ui/prop-color {:ru "цвет" :de "Farbe" :en "colour"}
   :ui/new-relation {:ru "Новая связь" :de "Neue Beziehung" :en "New relation"}
   :ui/new-relation-placeholder {:ru "как читается, например «выполняет»" :de "wie sie sich liest, z. B. «führt aus»" :en "how it reads, e.g. «performs»"}
   :ui/ontology-edit-on-map {:ru "Онтология правится на её карте: «+» — новый тип; линия между двумя типами — новая связь; поля типа — в его окне." :de "Die Ontologie wird auf ihrer Karte bearbeitet: «+» ist ein neuer Typ; eine Linie zwischen zwei Typen eine neue Verknüpfung; die Felder eines Typs stehen in seinem Fenster." :en "The ontology is edited on its map: «+» is a new type; a line between two types a new link; a type's fields are in its window."}
   :ui/ontologies {:ru "Онтологии" :de "Ontologien" :en "Ontologies"}
   :ui/ontologies-none {:ru "Онтологий пока нет. Начните новую." :de "Noch keine Ontologien. Beginnen Sie eine neue." :en "No ontologies yet. Start a new one."}
   :ui/used-by {:ru "графов с ней: {n}" :de "Graphen damit: {n}" :en "graphs using it: {n}"}
   :ui/open-now {:ru "открыт сейчас" :de "gerade geöffnet" :en "open now"}
   :ui/rename {:ru "Переименовать" :de "Umbenennen" :en "Rename"}
   :ui/delete {:ru "Удалить" :de "Löschen" :en "Delete"}
   :ui/error-graph-deleted {:ru "Граф «{title}» удалили — его больше нет." :de "Der Graph «{title}» wurde gelöscht — es gibt ihn nicht mehr." :en "The graph «{title}» was deleted — it is gone."}
   :ui/error-graph-not-yours {:ru "Графа «{title}» нет, или у вас нет к нему доступа. Доступ даёт владелец графа." :de "Den Graphen «{title}» gibt es nicht, oder Sie haben keinen Zugriff darauf. Zugriff gibt, wem der Graph gehört." :en "There is no graph «{title}», or you have no access to it. Its owner gives access."}
   :ui/error-lost-with-it {:ru "Не сохранено из введённого вами: {list}" :de "Von Ihren Eingaben nicht gespeichert: {list}" :en "Not saved of what you entered: {list}"}
   :ui/error-role-viewer {:ru "Граф «{title}» вам теперь можно только читать: изменения не сохраняются. Право изменять его даёт владелец графа." :de "Den Graphen «{title}» dürfen Sie jetzt nur noch lesen: Änderungen werden nicht gespeichert. Das Recht, ihn zu ändern, gibt, wem der Graph gehört." :en "You can only read the graph «{title}» now: changes are not saved. Its owner gives the right to change it."}
   :ui/copy-words {:ru "Скопировать" :de "Kopieren" :en "Copy"}
   :ui/words-copied {:ru "Текст скопирован" :de "Text kopiert" :en "Text copied"}
   :ui/error-graph-id-taken {:ru "Адрес {id} уже занят другим графом — этот граф не создан. Создайте его заново с другим адресом." :de "Die Adresse {id} gehört schon einem anderen Graphen — dieser Graph wurde nicht angelegt. Legen Sie ihn mit einer anderen Adresse neu an." :en "{id} is already another graph's address — this graph was not created. Create it again with another address."}
   :ui/error-property-misfit {:ru "Не сохранено: узлов, не подходящих к своему типу, — {n}. Первый: {detail}" :de "Nicht gespeichert: {n} Knoten {n|passt|passen} nicht zu {n|seinem|ihrem} Typ. Der erste: {detail}" :en "Not stored: {n} {n|node does|nodes do} not fit {n|its|their} type. The first: {detail}"}
   :ui/error-identity-taken {:ru "«{type}» с полем «{field}» = {value} уже есть — «{node}». Значение уникального поля называет один узел." :de "„{type}“ mit „{field}“ = {value} gibt es schon — „{node}“. Der Wert eines eindeutigen Feldes benennt einen Knoten." :en "A “{type}” with “{field}” = {value} already exists — “{node}”. A unique field's value names one node."}
   :ui/error-bad-model {:ru "Онтология не сходится — проблем: {n}. Первая: {detail}" :de "Die Ontologie geht nicht auf — Probleme: {n}. Das erste: {detail}" :en "The ontology does not add up — problems: {n}. The first: {detail}"}
   :ui/archive {:ru "В архив" :de "Archivieren" :en "Archive"}
   :ui/unarchive {:ru "Из архива" :de "Wiederherstellen" :en "Unarchive"}
   :ui/archived-graphs {:ru "Архив" :de "Archiv" :en "Archived"}
   :ui/delete-confirm {:ru "Удалить «{title}» навсегда? Он пропадёт у всех, кто с ним работает. Отменить нельзя — можно сначала скачать копию или убрать в архив." :de "«{title}» endgültig löschen? Er verschwindet für alle, die damit arbeiten. Das lässt sich nicht rückgängig machen — laden Sie vorher eine Kopie herunter oder archivieren Sie ihn." :en "Delete «{title}» for good? It disappears for everyone who works with it. This cannot be undone — download a copy first, or archive it instead."}
   :ui/error-ontology-in-use-hidden {:ru "Её используют графы, к которым у вас нет доступа." :de "Graphen, auf die Sie keinen Zugriff haben, verwenden sie." :en "Graphs you have no access to use it."}
   :ui/error-ontology-in-use {:ru "Её используют графы: {graphs} — сначала переведите их на другую онтологию." :de "Diese Graphen verwenden sie: {graphs} — stellen Sie sie zuerst auf eine andere Ontologie um." :en "These graphs use it: {graphs} — move them to another ontology first."}
   :ui/ontology-graph {:ru "онтология" :de "Ontologie" :en "ontology"}
   :ui/ontology-of {:ru "Онтология:" :de "Ontologie:" :en "Ontology:"}
   :ui/new-ontology-prompt {:ru "Название онтологии:" :de "Name der Ontologie:" :en "Ontology name:"}
   :ui/bound-to {:ru "Онтология этого графа:" :de "Die Ontologie dieses Graphen:" :en "This graph's ontology:"}
   :ui/sync-refused-closed {:ru "Последнюю версию онтологии граф не принял: она не подходит к его данным. Перевести граф на неё может тот, у кого есть доступ и к онтологии." :de "Die neueste Version der Ontologie hat dieser Graph nicht übernommen: Sie passt nicht zu seinen Daten. Umstellen kann ihn, wer auch auf die Ontologie Zugriff hat." :en "This graph did not take the newest version of the ontology: it does not fit its data. Someone with access to the ontology as well can move the graph to it."}
   :ui/sync-cut-off {:ru "Эта копия больше не получает изменений своей онтологии: ни у одного из владельцев копии нет доступа к этой онтологии." :de "Diese Kopie erhält keine Änderungen ihrer Ontologie mehr, weil keiner ihrer Besitzer diese Ontologie lesen darf." :en "This copy no longer gets changes of its ontology, because none of its owners may read that ontology."}
   :ui/sync-refused {:ru "Последнюю версию онтологии граф не принял — она сломала бы данные: {detail}" :de "Die neueste Version der Ontologie hat dieser Graph nicht übernommen — sie würde Daten brechen: {detail}" :en "This graph did not take the newest version of the ontology — it would break data: {detail}"}
   :ui/ontology-users {:ru "Графы на этой онтологии" :de "Graphen auf dieser Ontologie" :en "Graphs on this ontology"}
   ;; published versions (wiki/Ontology-Includes.md § 2.0)
   :ui/versions {:ru "Версии" :de "Versionen" :en "Versions"}
   :ui/releases {:ru "Релизы" :de "Releases" :en "Releases"}
   :ui/versions-hint {:ru "Опубликованная версия не меняется — другие онтологии включают её по номеру. Только добавления — младший номер; всё, что может сломать включающих, — старший."
                      :de "Eine veröffentlichte Version ändert sich nie — andere Ontologien binden sie mit ihrer Nummer ein. Nur Ergänzungen: Neben-Version; was Einbindende brechen kann: Haupt-Version."
                      :en "A published version never changes — other ontologies include it by its number. Additions only: a minor number; anything that could break an includer: a major one."}
   :ui/releases-hint {:ru "Релиз — неизменный снимок графа; номер даёт сервер." :de "Ein Release ist ein unveränderlicher Schnappschuss des Graphen; die Nummer vergibt der Server." :en "A release is an unchanging snapshot of the graph; the server numbers it."}
   ;; a release's approval (maker-checker, E11), checks, export and import
   :ui/rel-proposed {:ru "предложен" :de "vorgeschlagen" :en "proposed"}
   :ui/rel-approved {:ru "одобрен" :de "freigegeben" :en "approved"}
   :ui/rel-rejected {:ru "отклонён" :de "abgelehnt" :en "rejected"}
   :ui/rel-approved-by {:ru "одобрил(а) {who}, {day}" :de "freigegeben von {who}, {day}" :en "approved by {who}, {day}"}
   :ui/rel-auto {:ru "одобрен сразу: вход не включён" :de "sofort freigegeben: keine Anmeldung eingeschaltet" :en "approved at once: sign-in is off"}
   :ui/rel-rejected-by {:ru "отклонил(а) {who}: {reason}" :de "abgelehnt von {who}: {reason}" :en "rejected by {who}: {reason}"}
   :ui/rel-check-passed {:ru "пройдена" :de "bestanden" :en "passed"}
   :ui/rel-check-failed {:ru "не пройдена" :de "fehlgeschlagen" :en "failed"}
   :ui/rel-check-pending {:ru "идёт" :de "läuft" :en "pending"}
   :ui/rel-check-run {:ru "прогон" :de "Lauf" :en "the run"}
   :ui/rel-imported {:ru "импортирован: {graph} {version}" :de "importiert: {graph} {version}" :en "imported: {graph} {version}"}
   :ui/rel-approve {:ru "Одобрить" :de "Freigeben" :en "Approve"}
   :ui/rel-reject {:ru "Отклонить" :de "Ablehnen" :en "Reject"}
   :ui/rel-reason {:ru "Почему?" :de "Warum?" :en "Why?"}
   :ui/rel-export {:ru "Экспорт" :de "Exportieren" :en "Export"}
   :ui/rel-import {:ru "Импортировать релиз…" :de "Release importieren…" :en "Import release…"}
   :ui/rel-import-ask {:ru "Заменить содержимое графа «{title}»?" :de "Inhalt des Graphen „{title}“ ersetzen?" :en "Replace what “{title}” holds?"}
   :ui/rel-import-replaces {:ru "Сейчас в графе «{title}» узлов: {n}. Документы в нём останутся, а узлы и связи станут такими, как в релизе {version} графа «{source}»:" :de "Der Graph „{title}“ hat jetzt {n} {n|Knoten|Knoten}. Seine Dokumente bleiben, Knoten und Verknüpfungen werden wie in Release {version} von „{source}“:" :en "“{title}” now has {n} {n|node|nodes}. Its documents stay; its nodes and links become those of release {version} of “{source}”:"}
   :ui/rel-import-removed {:ru "узлов будет удалено: {n}" :de "{n} {n|Knoten wird|Knoten werden} entfernt" :en "{n} {n|node is|nodes are} removed"}
   :ui/rel-import-changed {:ru "узлов изменится: {n}" :de "{n} {n|Knoten ändert|Knoten ändern} sich" :en "{n} {n|node changes|nodes change}"}
   :ui/rel-import-added {:ru "узлов добавится: {n}" :de "{n} {n|Knoten kommt|Knoten kommen} dazu" :en "{n} {n|node is|nodes are} added"}
   :ui/rel-import-links {:ru "связей будет удалено: {removed}, изменится: {changed}, добавится: {added}" :de "Verknüpfungen: {removed} entfernt, {changed} geändert, {added} neu" :en "links: {removed} removed, {changed} changed, {added} added"}
   :ui/rel-import-pins {:ru "Граф останется на версии онтологии {ontology}: её новые правки в него не придут. Кнопка «Отменить» импорт не вернёт — прежнее содержимое останется только в истории графа." :de "Der Graph bleibt auf der Ontologie-Version {ontology}: spätere Änderungen daran kommen nicht mehr an. „Rückgängig“ nimmt den Import nicht zurück — der alte Inhalt bleibt nur im Verlauf des Graphen." :en "The graph stays on ontology version {ontology}: later changes to it no longer arrive. Undo does not take the import back — the old content stays only in the graph's history."}
   :ui/rel-import-moved {:ru "Граф тем временем изменился. Числа ниже — новые." :de "Der Graph hat sich inzwischen geändert. Die Zahlen unten sind neu." :en "The graph has changed meanwhile. The numbers below are new."}
   :ui/rel-import-unchanged {:ru "Этот релиз здесь уже есть: {v}. Граф не изменён." :de "Dieses Release ist hier schon vorhanden: {v}. Der Graph ist unverändert." :en "This release is already here: {v}. The graph is unchanged."}
   :ui/rel-import-in-course {:ru "В релизе нет узла «{node}», а здесь его изучают в курсе. Сначала уберите его из целей курса." :de "Dem Release fehlt der Knoten „{node}“, hier ist er aber Ziel eines Kurses. Nehmen Sie ihn zuerst aus den Kurszielen." :en "The release lacks the node “{node}”, and a course here teaches it. Take it out of the course targets first."}
   :ui/rel-import-material {:ru "В релизе нет узла «{node}», а здесь у него есть материалы или вопросы. Сначала удалите этот узел здесь." :de "Dem Release fehlt der Knoten „{node}“, hier hat er aber Materialien oder Fragen. Löschen Sie ihn zuerst hier." :en "The release lacks the node “{node}”, and here it has material or questions. Delete it here first."}
   :ui/rel-import-yes {:ru "Заменить" :de "Ersetzen" :en "Replace"}
   :ui/rel-authored {:ru "Вы меняли «{what}» в этом релизе — одобрить его должен другой редактор." :de "Sie haben «{what}» in diesem Release geändert — ein anderer Bearbeiter gibt es frei." :en "You changed «{what}» in this release — another editor approves it."}
   :ui/rel-checks {:ru "Сначала должны пройти обязательные проверки: {checks}." :de "Erst müssen die Pflichtprüfungen bestehen: {checks}." :en "The required checks must pass first: {checks}."}
   :ui/rel-decided {:ru "Этот релиз уже одобрен или отклонён." :de "Dieses Release ist schon freigegeben oder abgelehnt." :en "This release is already approved or rejected."}
   :ui/rel-no-person {:ru "Релиз одобряет человек, вошедший в систему." :de "Ein Release gibt eine angemeldete Person frei." :en "A release is approved by a person who has signed in."}
   :ui/rel-ontology-missing {:ru "Сначала опубликуйте здесь {urn}." :de "Veröffentlichen Sie zuerst hier {urn}." :en "Publish {urn} here first."}
   :ui/rel-bad-bundle {:ru "Это не файл релиза Loretile, или его изменили после экспорта." :de "Das ist keine Loretile-Release-Datei, oder sie wurde nach dem Export geändert." :en "This is no Loretile release file, or it was changed after export."}
   :ui/versions-none {:ru "Пока ничего не опубликовано." :de "Noch nichts veröffentlicht." :en "Nothing published yet."}
   :ui/publish-version {:ru "Опубликовать версию…" :de "Version veröffentlichen…" :en "Publish version…"}
   :ui/publish-release {:ru "Опубликовать релиз" :de "Release veröffentlichen" :en "Publish release"}
   :ui/publish {:ru "Опубликовать" :de "Veröffentlichen" :en "Publish"}
   :ui/version-number {:ru "Номер" :de "Nummer" :en "Number"}
   :ui/version-note {:ru "Заметка" :de "Notiz" :en "Note"}
   :ui/vr-needs-major {:ru "Это может сломать онтологии, которые её включают, — нужна старшая версия ({v}):" :de "Das kann einbindende Ontologien brechen — eine Haupt-Version ist nötig ({v}):" :en "This could break the ontologies that include it — it needs a major version ({v}):"}
   :ui/vr-not-semver {:ru "Номер версии — три числа через точку: 1.2.0." :de "Eine Versionsnummer sind drei Zahlen mit Punkten: 1.2.0." :en "A version number is three numbers with dots: 1.2.0."}
   :ui/vr-unchanged {:ru "Ничего не изменилось с версии {v}." :de "Seit Version {v} hat sich nichts geändert." :en "Nothing changed since {v}."}
   :ui/vr-not-greater {:ru "Номер должен быть больше {v}." :de "Die Nummer muss größer als {v} sein." :en "The number must be greater than {v}."}
   :ui/vr-model-problems {:ru "Проверка онтологии находит ошибки — сначала исправьте их." :de "Die Prüfung der Ontologie findet Fehler — beheben Sie sie zuerst." :en "The ontology check finds problems — fix them first."}
   :ui/vr-ontology-unpublished {:ru "Сначала опубликуйте онтологию «{onto}»: релиз записывает опубликованную версию, на которой он сделан." :de "Veröffentlichen Sie zuerst die Ontologie «{onto}»: ein Release hält die veröffentlichte Version fest, auf der es beruht." :en "Publish the ontology «{onto}» first: a release records the published version it is made on."}
   :ui/vr-no-ontology {:ru "Релиз делается на опубликованной онтологии: привяжите граф к онтологии и опубликуйте её." :de "Ein Release beruht auf einer veröffentlichten Ontologie: binden Sie den Graphen an eine und veröffentlichen Sie sie." :en "A release is made on a published ontology: bind the graph to one and publish it."}
   :ui/vr-removed {:ru "удалено: {what}" :de "entfernt: {what}" :en "removed: {what}"}
   :ui/vr-kind-changed {:ru "стало другим видом: {what}" :de "zu einer anderen Art geworden: {what}" :en "turned into another kind: {what}"}
   :ui/vr-identity-changed {:ru "изменён ключ: {what}" :de "Schlüssel geändert: {what}" :en "its key changed: {what}"}
   :ui/vr-implements {:ru "{what} больше не реализует {iface}" :de "{what} implementiert {iface} nicht mehr" :en "{what} no longer implements {iface}"}
   :ui/vr-field-removed {:ru "удалено поле {what}" :de "Feld entfernt: {what}" :en "field removed: {what}"}
   :ui/vr-required {:ru "поле стало обязательным: {what}" :de "Feld wurde Pflicht: {what}" :en "field made required: {what}"}
   :ui/vr-narrowed {:ru "сужено: {what}" :de "eingeschränkt: {what}" :en "narrowed: {what}"}
   :ui/vr-ends-narrowed {:ru "у связи {what} меньше типов на концах" :de "die Beziehung {what} verbindet weniger Typen" :en "the relation {what} joins fewer types"}
   :ui/vr-question-removed {:ru "удалён вопрос: {what}" :de "Frage entfernt: {what}" :en "question removed: {what}"}
   ;; includes (wiki/Ontology-Includes.md § 2.4)
   :ui/includes {:ru "Включает" :de "Bindet ein" :en "Includes"}
   :ui/includes-hint {:ru "Опубликованные версии других онтологий: их типы и связи доступны здесь под префиксом, но правятся только у себя."
                      :de "Veröffentlichte Versionen anderer Ontologien: ihre Typen und Beziehungen stehen hier unter einem Präfix bereit, geändert werden sie nur dort."
                      :en "Published versions of other ontologies: their types and relations are usable here under a prefix, changed only where they live."}
   :ui/includes-none {:ru "Пока ничего не включено." :de "Noch nichts eingebunden." :en "Nothing included yet."}
   :ui/include-prefix-is {:ru "префикс {p}" :de "Präfix {p}" :en "prefix {p}"}
   :ui/include-brings {:ru "приносит {list}" :de "bringt {list} mit" :en "brings {list}"}
   :ui/include-newer {:ru "есть новая версия {v}" :de "neuere Version {v} verfügbar" :en "newer version {v} available"}
   :ui/include-update {:ru "Обновить" :de "Aktualisieren" :en "Update"}
   :ui/include-update-all {:ru "Обновить все" :de "Alle aktualisieren" :en "Update all"}
   :ui/include-remove {:ru "Убрать" :de "Entfernen" :en "Remove"}
   :ui/include-open {:ru "Включить онтологию…" :de "Ontologie einbinden…" :en "Include an ontology…"}
   :ui/include-which {:ru "Онтология" :de "Ontologie" :en "Ontology"}
   :ui/include-version {:ru "Версия" :de "Version" :en "Version"}
   :ui/include-prefix {:ru "Префикс" :de "Präfix" :en "Prefix"}
   :ui/include-preview {:ru "Проверить" :de "Vorschau" :en "Preview"}
   :ui/include-apply {:ru "Применить" :de "Anwenden" :en "Apply"}
   :ui/include-ok {:ru "Ничего не ломается." :de "Nichts bricht." :en "Nothing breaks."}
   :ui/include-none-available {:ru "На сервере нет других онтологий с опубликованными версиями." :de "Auf dem Server gibt es keine anderen Ontologien mit veröffentlichten Versionen." :en "The server holds no other ontology with published versions."}
   :ui/include-data-refuses {:ru "Граф «{graph}» не примет новую версию:" :de "Der Graph «{graph}» würde die neue Version nicht übernehmen:" :en "The graph «{graph}» would not take the new version:"}
   :ui/inc-in-use {:ru "Это ещё используют собственные объявления онтологии: {what}" :de "Das verwenden die eigenen Deklarationen der Ontologie noch: {what}" :en "The ontology's own declarations still use it: {what}"}
   :ui/inc-diamond {:ru "{what} оказалась бы включена в двух версиях — обновите их вместе." :de "{what} wäre in zwei Versionen eingebunden — aktualisieren Sie sie zusammen." :en "{what} would be included at two versions — update them together."}
   :ui/inc-prefix-taken {:ru "Префикс «{prefix}» уже обозначает другую онтологию." :de "Das Präfix «{prefix}» bezeichnet schon eine andere Ontologie." :en "The prefix «{prefix}» already names another ontology."}
   :ui/inc-cycle {:ru "Онтология не может включать саму себя." :de "Eine Ontologie kann sich nicht selbst einbinden." :en "An ontology cannot include itself."}
   ;; includes, slices 3–4: a deleted source, «included by», the map and the popup
   :ui/include-source-absent {:ru "источника нет на этом сервере, или у вас нет к нему доступа; копия сохранена" :de "Quelle nicht auf diesem Server, oder Sie haben keinen Zugriff; die Kopie bleibt" :en "its source is not on this server, or you have no access to it; the copy is kept"}
   :ui/included-by {:ru "включена в онтологии: {n}" :de "in Ontologien eingebunden: {n}" :en "included by {n}"}
   :ui/hide-included {:ru "Скрыть включённое" :de "Eingebundenes ausblenden" :en "Hide included"}
   :ui/show-included {:ru "Показать включённое" :de "Eingebundenes zeigen" :en "Show included"}
   :ui/included-from-version {:ru "Из «{title}», версия {v} — здесь только для чтения." :de "Aus «{title}», Version {v} — hier nur lesbar." :en "From «{title}», version {v} — read-only here."}
   :ui/inc-model-first {:ru "Проверка этой онтологии находит ошибки — сначала исправьте их." :de "Die Prüfung dieser Ontologie findet Fehler — beheben Sie sie zuerst." :en "This ontology's check finds problems — fix them first."}
   :ui/ontology-users-none{:ru "Эту онтологию пока не использует ни один граф." :de "Noch verwendet kein Graph diese Ontologie." :en "No graph uses this ontology yet."}
   :ui/new-graph-from-ontology {:ru "Новый граф на этой онтологии" :de "Neuer Graph auf dieser Ontologie" :en "New graph on this ontology"}
   :ui/error-ontology-graph-only {:ru "В графе онтологии живут только типы и связи." :de "Ein Ontologie-Graph enthält nur Typen und Verknüpfungen." :en "An ontology graph holds only types and links."}
   :ui/error-ontology-elsewhere {:ru "Онтология этого графа правится в графе «{title}»." :de "Die Ontologie dieses Graphen wird im Graphen «{title}» bearbeitet." :en "This graph's ontology is edited in the graph «{title}»."}
   :ui/error-ontology-breaks-data {:ru "Эта версия онтологии убрала бы то, чем пользуются данные: {detail}" :de "Diese Version der Ontologie entfernte, was die Daten verwenden: {detail}" :en "This version of the ontology would remove what the data uses: {detail}"}
   :ui/error-no-ontology {:ru "Онтологии {id} нет на этом сервере, или у вас нет к ней доступа. Загрузите сначала её или попросите доступ у владельца."
                          :de "Die Ontologie {id} gibt es auf diesem Server nicht, oder Sie haben keinen Zugriff darauf. Laden Sie zuerst sie, oder bitten Sie ihren Besitzer um Zugriff."
                          :en "The ontology {id} is not on this server, or you have no access to it. Load it first, or ask its owner for access."}
   :ui/error-no-whole-ontology {:ru "Онтология ещё не готова: нужен хотя бы один тип." :de "Die Ontologie ist noch nicht fertig: mindestens ein Typ nötig." :en "The ontology is not ready yet: it needs at least one type."}
   :ui/new-graph-prompt {:ru "Название — например, «Системы нашей команды»" :de "Name — z. B. «Systeme unseres Teams»" :en "Name — e.g. «Our team's systems»"}
   :ui/new-graph-name {:ru "Название графа" :de "Name des Graphen" :en "Graph name"}
   :ui/new-graph-what {:ru "Что будете описывать?" :de "Was möchten Sie beschreiben?" :en "What will you describe?"}
   :ui/ontology-gloss {:ru "Онтология — какие бывают вещи, их поля и связи; граф данных — сами вещи." :de "Ontologie — welche Dinge es gibt, ihre Felder und Verbindungen; Datengraph — die Dinge selbst." :en "Ontology — the kinds of things, their fields and links; data graph — the things themselves."}
   :ui/new-graph-model {:ru "Свою онтологию" :de "Ihre eigene Ontologie" :en "Your own ontology"}
   :ui/new-graph-model-hint {:ru "Сервисы, люди, системы — какие бывают вещи и как они связаны. Будет два графа: онтология и сами данные." :de "Dienste, Menschen, Systeme — welche Dinge es gibt und wie sie zusammenhängen. Es entstehen zwei Graphen: die Ontologie und die Daten." :en "Services, people, systems — what kinds of things there are and how they connect. Two graphs: the ontology and the data itself."}
   :ui/new-graph-model-only {:ru "Только онтология" :de "Nur die Ontologie" :en "Ontology only"}
   :ui/new-graph-model-only-hint {:ru "Какие бывают вещи, их поля и связи — без данных. Граф по ней можно сделать потом." :de "Welche Dinge es gibt, ihre Felder und Verbindungen — ohne Daten. Ein Graph danach kommt später." :en "What kinds of things there are, their fields and links — no data. A graph on it can come later."}
   ;; an ontology of one's own may start from the opt-in FIBO pack (issue #17)
   :ui/start-from {:ru "С чего начать" :de "Womit beginnen" :en "Start from"}
   :ui/start-empty {:ru "С чистого листа" :de "Leer beginnen" :en "Start empty"}
   :ui/start-fibo {:ru "С FIBO (финансы)" :de "Mit FIBO beginnen (Finanzen)" :en "Start from FIBO (finance)"}
   :ui/fibo-notice {:ru "Типы FIBO для кредитного риска — стороны и роли, юрлица и владение, кредиты, залоги, гарантии — войдут в онтологию только для чтения; свои вы добавите рядом. Based on FIBO © Enterprise Data Management Council, MIT License." :de "Die FIBO-Typen zum Kreditrisiko — Parteien und Rollen, Rechtsträger und Eigentum, Kredite, Sicherheiten, Garantien — kommen schreibgeschützt in die Ontologie; eigene ergänzen Sie daneben. Based on FIBO © Enterprise Data Management Council, MIT License." :en "FIBO's credit-risk types — parties and roles, legal entities and ownership, loans, collateral, guaranties — come into the ontology read-only; you add your own beside them. Based on FIBO © Enterprise Data Management Council, MIT License."}
   :ui/new-graph-on-model {:ru "По готовой онтологии: {title}" :de "Nach einer fertigen Ontologie: {title}" :en "On a ready ontology: {title}"}
   :ui/new-graph-on-model-hint {:ru "Какие бывают вещи и связи, уже описано — остаётся заполнить." :de "Welche Dinge und Verbindungen es gibt, ist schon beschrieben — es bleibt das Ausfüllen." :en "The kinds of things and links are already described — you fill it in."}
   :ui/new-graph-more {:ru "Дополнительно" :de "Weitere Einstellungen" :en "More settings"}
   :ui/model-title {:ru "{title} — онтология" :de "{title} — Ontologie" :en "{title} — ontology"}
   :ui/graph-id {:ru "Адрес (URN)" :de "Adresse (URN)" :en "Address (URN)"}
   :ui/graph-id-bad {:ru "Адрес графа — URN: urn:пространство:имя[:имя…], например urn:acme:architecture:prod. Латиница, цифры и . _ ~ -, без «/»." :de "Die Adresse eines Graphen ist ein URN: urn:namensraum:name[:name…], z. B. urn:acme:architecture:prod. Lateinische Buchstaben, Ziffern und . _ ~ -, kein «/»." :en "A graph's address is a URN: urn:namespace:name[:name…], e.g. urn:acme:architecture:prod. Latin letters, digits and . _ ~ -, no «/»."}
   :ui/graph-id-in-use {:ru "Адрес {id} уже занят — выберите другой." :de "Die Adresse {id} ist schon vergeben — wählen Sie eine andere." :en "{id} is already taken — choose another."}
   ;; --- ontology profiles (wiki/Profiles.md): a graph speaks its own vocabulary ---
   :ui/new-graph-ontology {:ru "Новый граф по онтологии…" :de "Neuer Graph nach einer Ontologie…" :en "New graph from an ontology…"}
   :ui/new-graph-interview {:ru "Новый граф с ассистентом…" :de "Neuer Graph mit dem Assistenten…" :en "New graph with the assistant…"}
   :ui/new-graph-interview-prompt {:ru "Название нового графа — ассистент спросит, для чего он, и предложит онтологию" :de "Name des neuen Graphen — der Assistent fragt, wofür er ist, und schlägt eine Ontologie vor" :en "Name the new graph — the assistant will ask what it is for and propose an ontology"}
   :ui/ontology {:ru "Онтология графа" :de "Ontologie des Graphen" :en "Graph ontology"}
   :ui/ontology-hint {:ru "Онтология этого графа: типы узлов и связи, заданные файлом при создании. Ассистент и карта говорят на ней." :de "Die Ontologie dieses Graphen: Knotentypen und Verknüpfungen aus der Datei bei der Erstellung. Assistent und Karte sprechen sie." :en "This graph's ontology: node types and links from the file it was created with. The assistant and the map speak it."}
   :ui/node-types {:ru "Типы узлов" :de "Knotentypen" :en "Node types"}
   :ui/relations {:ru "Связи" :de "Verknüpfungen" :en "Links"}
   :ui/bound-lead {:ru "Отсюда берутся типы узлов и связи. Онтология правится в своём графе — изменения приходят сюда сами." :de "Von dort kommen die Knotentypen und Verknüpfungen. Die Ontologie wird in ihrem eigenen Graphen bearbeitet — Änderungen kommen von selbst hierher." :en "The node types and links come from it. The ontology is edited in its own graph — changes arrive here by themselves."}
   :ui/pinned-to {:ru "Закреплён за «{onto}» {version}: граф хранит копию этой опубликованной версии, изменения онтологии сюда не приходят." :de "Festgelegt auf «{onto}» {version}: der Graph behält die Kopie dieser veröffentlichten Version, Änderungen der Ontologie kommen nicht hierher." :en "Pinned to «{onto}» {version}: the graph keeps the copy of that published version; changes to the ontology do not reach it."}
   :ui/open-model {:ru "Открыть онтологию" :de "Ontologie öffnen" :en "Open the ontology"}
   :ui/onto-id-hint {:ru "Идентификатор: его читают экспорт и программы, которые читают граф (агенты)" :de "Die Kennung: Exporte und Programme, die den Graphen lesen (Agenten), lesen sie" :en "The id: exports and programs that read the graph (agents) read it"}
   :ui/vt-example {:ru "например: {x}" :de "z. B.: {x}" :en "e.g. {x}"}
   :ui/vt-pattern {:ru "по шаблону" :de "nach Muster" :en "by pattern"}
   :ui/vt-pattern-hint {:ru "Шаблон (регулярное выражение): {p}" :de "Muster (regulärer Ausdruck): {p}" :en "Pattern (regular expression): {p}"}
   :ui/rel-label {:ru "читается" :de "liest sich" :en "reads"}
   :ui/rel-inverse {:ru "обратно" :de "umgekehrt" :en "inverse"}
   :ui/rel-from-to {:ru "от → к" :de "von → zu" :en "from → to"}
   :ui/rel-ordering {:ru "карта выстраивается слоями по этой связи" :de "die Karte ordnet sich danach in Schichten" :en "the map lays out in layers by it"}
   :ui/rel-acyclic {:ru "без замкнутых кругов (A → B → A)" :de "ohne Kreise (A → B → A)" :en "no loops (A → B → A)"}
   :ui/rel-symmetric {:ru "симметрична" :de "symmetrisch" :en "symmetric"}
   :ui/edge-grounded-in {:ru "основано на документе" :de "gestützt auf das Dokument" :en "based on the document"}
   :ui/edge-grounds {:ru "основание для" :de "Grundlage für" :en "grounds"}
   :ui/edge-implements {:ru "реализует интерфейс" :de "implementiert die Schnittstelle" :en "implements"}
   :ui/edge-implemented-by {:ru "интерфейс для" :de "Schnittstelle für" :en "interface of"}
   :ui/edge-extends {:ru "расширяет" :de "erweitert" :en "extends"}
   :ui/edge-extended-by {:ru "дополнено в" :de "erweitert durch" :en "extended by"}
   :ui/no-relation-fits {:ru "Ни одна связь онтологии не соединяет узлы этих типов." :de "Keine Verknüpfung der Ontologie verbindet Knoten dieser Typen." :en "No link of the ontology joins nodes of these types."}
   :ui/error-unknown-relation {:ru "Такой связи нет в онтологии графа: {detail}" :de "Diese Verknüpfung kennt die Ontologie nicht: {detail}" :en "The graph's ontology has no such link: {detail}"}
   :ui/error-relation-misfit {:ru "Связь не соединяет узлы этих типов: {detail}" :de "Die Relation verbindet Knoten dieser Typen nicht: {detail}" :en "The relation does not join nodes of these types: {detail}"}
   :ui/error-unknown-node-type {:ru "Такого типа узла нет в онтологии: {detail}" :de "Diesen Knotentyp kennt die Ontologie nicht: {detail}" :en "The ontology has no such node type: {detail}"}
   :ui/error-profile-locked {:ru "Онтология задаётся один раз, для пустого графа." :de "Die Ontologie wird einmal festgelegt, für einen leeren Graphen." :en "The ontology is set once, for an empty graph."}
   :ui/error-bad-profile {:ru "Файл онтологии не принят: {detail}" :de "Ontologie-Datei abgelehnt: {detail}" :en "Ontology file refused: {detail}"}
   :ui/pitfalls {:ru "Проверка" :de "Prüfung" :en "Checks"}
   :ui/pitfalls-none {:ru "Ничего подозрительного: нет узлов без связей, нет связей в обе стороны, каждый тип и каждая связь в деле." :de "Nichts Verdächtiges: keine Knoten ohne Verknüpfungen, keine Verknüpfung in beide Richtungen, jeder Typ und jede Verknüpfung in Gebrauch." :en "Nothing suspicious: no node without links, no link used both ways, every type and link in use."}
   :ui/pit-symmetric {:ru "«{a}» и «{b}» связаны «{rel}» в обе стороны — направление неясно" :de "„{a}“ und „{b}“ sind über „{rel}“ in beide Richtungen verbunden — die Richtung ist unklar" :en "“{a}” and “{b}” are linked by “{rel}” both ways — the direction is unclear"}
   :ui/pit-isolated {:ru "Узел без единой связи:" :de "Knoten ohne eine einzige Verknüpfung:" :en "A node with no link at all:"}
   :ui/pit-isolated-more {:ru "… и ещё {n} {n|узел|узла|узлов} без связей" :de "… und {n} {n|weiterer|weitere} Knoten ohne Verknüpfung" :en "… and {n} more {n|node|nodes} with no link"}
   :ui/report-failed {:ru "Не получилось посчитать это по всему графу — попробуйте ещё раз." :de "Das ließ sich nicht über den ganzen Graphen zählen — bitte noch einmal versuchen." :en "Could not count this over the whole graph — please try again."}
   :ui/pit-unused-type {:ru "Тип «{t}» не используется ни одним узлом" :de "Typ „{t}“ wird von keinem Knoten verwendet" :en "Type “{t}” is used by no node"}
   :ui/pit-unused-relation {:ru "Связь «{rel}» не используется ни одной парой узлов" :de "Relation „{rel}“ wird von keinem Knotenpaar verwendet" :en "Relation “{rel}” is used by no pair of nodes"}
   :ui/probe-ontology {:ru "Спросить ассистента: на что онтология не отвечает (ИИ)" :de "Den Assistenten fragen: was die Ontologie nicht beantwortet (KI)" :en "Ask the assistant: what the ontology cannot answer (AI)"}
   :ui/cqs {:ru "Вопросы, на которые граф должен отвечать (вопросы компетенции)" :de "Fragen, die der Graph beantworten muss (Kompetenzfragen)" :en "Questions the graph must answer (competency questions)"}
   :ui/cqs-hint {:ru "На что граф обязан отвечать. Вопрос с шаблоном проверяется по графу: у каждого узла типа «от» должна быть такая связь — узлы без неё и есть пробелы."
                 :de "Was der Graph beantworten muss. Eine Frage mit Muster wird am Graphen geprüft: jeder Knoten des Von-Typs braucht diese Relation — Knoten ohne sie sind die Lücken."
                 :en "What the graph must be able to answer. A question with a pattern is checked over the graph: every node of the from-type needs that relation — nodes without it are the gaps."}
   :ui/cq-answered {:ru "отвечено {a} из {n}" :de "{a} von {n} beantwortet" :en "answered {a} of {n}"}
   :ui/cq-no-pattern {:ru "без шаблона — судит человек" :de "ohne Muster — ein Mensch urteilt" :en "no pattern — a person judges"}
   :ui/cq-gaps {:ru "пробелы: " :de "Lücken: " :en "gaps: "}
   :ui/cq-question-placeholder {:ru "Вопрос, на который граф должен отвечать" :de "Frage, die der Graph beantworten muss" :en "A question the graph must answer"}
   :ui/cq-pattern {:ru "отвечает связь" :de "beantwortet Relation" :en "answered by relation"}
   :ui/cq-dir-out {:ru "узел — связь →" :de "Knoten — Relation →" :en "node — relation →"}
   :ui/cq-dir-in {:ru "→ связь — узел" :de "→ Relation — Knoten" :en "→ relation — node"}
   :ui/cq-any-type {:ru "любой тип" :de "jeder Typ" :en "any type"}
   :ui/cq-no-pattern-opt {:ru "без шаблона" :de "ohne Muster" :en "no pattern"}
   :ui/cq-added {:ru "Вопрос записан" :de "Frage gespeichert" :en "Question recorded"}
   :ui/add-cq {:ru "+ вопрос" :de "+ Frage" :en "+ question"}
   :ui/rel-unjustified {:ru "ни один вопрос не требует" :de "keine Frage braucht sie" :en "no question needs it"}
   :ui/add-relation {:ru "+ связь" :de "+ Relation" :en "+ relation"}
   :ui/add-node-type {:ru "+ тип узла" :de "+ Knotentyp" :en "+ node type"}
   :ui/rel-id-placeholder {:ru "id (латиницей)" :de "id (lateinisch)" :en "id (latin)"}
   :ui/rel-label-placeholder {:ru "читается как…" :de "liest sich als…" :en "reads as…"}
   :ui/rel-inverse-placeholder {:ru "обратно читается как…" :de "umgekehrt liest sich als…" :en "inverse reads as…"}
   :ui/type-label-placeholder {:ru "название типа" :de "Typname" :en "type name"}
   :ui/relation-added {:ru "Связь добавлена в онтологию" :de "Verknüpfung zur Ontologie hinzugefügt" :en "Link added to the ontology"}
   :ui/node-type-added {:ru "Тип узла добавлен" :de "Knotentyp hinzugefügt" :en "Node type added"}
   :ui/node-gaps {:ru "Без ответа" :de "Unbeantwortet" :en "Unanswered"}
   :ui/cq-tracker {:ru "ответ есть у {a} из {n} {n|узла|узлов|узлов}" :de "{a} von {n} Knoten beantwortet" :en "{a} of {n} {n|node|nodes} answer"}
   :ui/model-check {:ru "Проверка онтологии" :de "Ontologieprüfung" :en "Ontology check"}
   :ui/model-check-hint {:ru "Что в описании типов не сходится. Пока это есть, графы на этой онтологии не получают её новую версию." :de "Was in der Beschreibung der Typen nicht aufgeht. Solange es besteht, bekommen die Graphen auf dieser Ontologie ihre neue Version nicht." :en "What in the types' description does not add up. While it does, the graphs on this ontology do not get its new version."}
   :ui/model-check-principle {:ru "Принцип: {rule}" :de "Grundsatz: {rule}" :en "Principle: {rule}"}
   :ui/model-problems-badge {:ru "Проблем онтологии: {n}" :de "Ontologieprobleme: {n}" :en "Ontology problems: {n}"}
   :ui/node-look {:ru "Оформление" :de "Darstellung" :en "Look"}
   :ui/interfaces {:ru "Интерфейсы — поля, общие для нескольких типов" :de "Schnittstellen — Felder, die mehrere Typen teilen" :en "Interfaces — fields several types share"}
   :ui/iface-members {:ru "реализуют" :de "implementiert von" :en "implemented by"}
   :ui/iface-fields {:ru "поля" :de "Felder" :en "fields"}
   :ui/value-types {:ru "Форматы значений (типы значений)" :de "Werteformate (Werttypen)" :en "Value formats (value types)"}
   ;; --- what the vocabulary means, who owns the graph, RDF out (2026-10-21) ---
   :ui/describe {:ru "описать" :de "beschreiben" :en "describe"}
   :ui/describe-placeholder {:ru "Одно предложение: что это значит и в какую сторону читается"
                             :de "Ein Satz: was es bedeutet und in welche Richtung es sich liest"
                             :en "One sentence: what it means and which way it reads"}
   :ui/description-saved {:ru "Описание записано" :de "Beschreibung gespeichert" :en "Description saved"}
   :ui/vocab-hint {:ru "Описание читают ассистент и программы, которые читают граф (агенты). Одно предложение на тип и на связь: что это и в какую сторону читается." :de "Die Beschreibung lesen der Assistent und Programme, die den Graphen lesen (Agenten). Ein Satz je Typ und Verknüpfung: was es ist und in welche Richtung es sich liest." :en "The assistant and programs that read the graph (agents) read the description. One sentence per type and link: what it is and which way it reads."}
   :ui/owner {:ru "Владелец графа" :de "Verantwortlich für den Graphen" :en "Graph owner"}
   :ui/owner-hint {:ru "Кто отвечает за граф и как с ними связаться. Программы, которые читают граф (агенты), видят это первым." :de "Wer für den Graphen verantwortlich ist und wie man sie erreicht. Programme, die den Graphen lesen (Agenten), sehen das zuerst." :en "Who answers for the graph and how to reach them. Programs that read the graph (agents) see this first."}
   :ui/owner-team-placeholder {:ru "команда" :de "Team" :en "team"}
   :ui/owner-contact-placeholder {:ru "почта, канал или телефон" :de "E-Mail, Kanal oder Telefon" :en "email, channel or phone"}
   :ui/owner-save {:ru "Сохранить" :de "Speichern" :en "Save"}
   :ui/owner-saved {:ru "Владелец записан" :de "Verantwortliche gespeichert" :en "Owner saved"}
   :ui/error-bad-ontology {:ru "Онтология не прочитана: {detail}" :de "Ontologie nicht gelesen: {detail}" :en "Ontology not read: {detail}"}
   :ui/onto-imported {:ru "Онтология загружена: типов узлов — {t}, связей — {r}." :de "Ontologie geladen: {t} {t|Knotentyp|Knotentypen}, {r} {r|Verknüpfung|Verknüpfungen}." :en "Ontology loaded: {t} node {t|type|types}, {r} {r|link|links}."}
   :ui/onto-order-added {:ru "Файл не задаёт порядок, поэтому добавлена связь «comes after» — её можно описать или не использовать."
                         :de "Die Datei gibt keine Ordnung vor, daher wurde die Relation „comes after“ ergänzt — beschreiben oder ungenutzt lassen."
                         :en "The file sets no order, so a “comes after” relation was added — describe it or leave it unused."}
   :ui/onto-renamed {:ru "Переименованы (эти идентификаторы строят типизированную онтологию): {list}" :de "Umbenannt (diese Kennungen bauen eine typisierte Ontologie): {list}" :en "Renamed (these ids build a typed ontology): {list}"}
   :ui/onto-skipped {:ru "Из файла не вошло: {list}." :de "Aus der Datei nicht übernommen: {list}." :en "Left out of the file: {list}."}
   :ui/onto-skipped-subclasses {:ru "иерархия («A — вид B»)" :de "Hierarchie („A ist eine Art B“)" :en "the hierarchy («A is a kind of B»)"}
   :ui/onto-skipped-data-properties {:ru "свойства-значения" :de "Dateneigenschaften" :en "data properties"}
   :ui/onto-skipped-individuals {:ru "экземпляры" :de "Individuen" :en "individuals"}
   :ui/onto-skipped-skos-concepts {:ru "понятия SKOS" :de "SKOS-Begriffe" :en "SKOS concepts"}
   :ui/onto-skipped-restrictions {:ru "ограничения OWL" :de "OWL-Einschränkungen" :en "OWL restrictions"}
   :ui/onto-skipped-enumerations {:ru "перечисления" :de "Aufzählungen" :en "enumerations"}
   :ui/onto-skipped-open-relations {:ru "связи без типа на одном из концов" :de "Verknüpfungen ohne Typ an einem Ende" :en "links with no type at one end"}
   :ui/authorship {:ru "Добавлено: {a} · изменено: {b}, {d}" :de "Hinzugefügt von {a} · zuletzt geändert von {b} am {d}" :en "Added by {a} · last changed by {b} on {d}"}
   :ui/author-heading {:ru "Автор" :de "Autor·in" :en "Author"}
   :ui/author-roles {:ru "Роли: {roles}" :de "Rollen: {roles}" :en "Roles: {roles}"}
   :ui/account {:ru "Аккаунт: {name}" :de "Konto: {name}" :en "Account: {name}"}
   :ui/acting-as {:ru "в роли «{role}»" :de "handelt als «{role}»" :en "acting as {role}"}
   :ui/act-as {:ru "Действовать в роли" :de "Handeln als" :en "Act as"}
   :ui/all-my-roles {:ru "Все мои роли" :de "Alle meine Rollen" :en "All my roles"}
   :ui/still-you {:ru "Вы остаётесь собой: нельзя утвердить то, что начали сами."
                  :de "Sie bleiben Sie selbst: Was Sie begonnen haben, können Sie nicht freigeben."
                  :en "You are still you: you can't approve what you started."}
   :ui/author-lead {:ru "Ваше имя стоит на каждом вашем изменении — видно, кто что добавил." :de "Ihr Name steht an jeder Ihrer Änderungen — man sieht, wer was hinzugefügt hat." :en "Your name is on every change you make — everyone sees who added what."}
   :ui/author-placeholder {:ru "имя" :de "Name" :en "name"}
   :ui/author-saved {:ru "Имя записано" :de "Name gespeichert" :en "Name saved"}
   ;; --- the topic's structural moves and the expert's answers (2026-10-14) ---
   :ui/removed-material {:ru "Убранные материалы ({n})" :de "Entfernte Materialien ({n})" :en "Removed material ({n})"}
   :ui/restore-material {:ru "вернуть" :de "zurückholen" :en "restore"}
   :ui/restored {:ru "Материал возвращён" :de "Material zurückgeholt" :en "Material restored"}
   :ui/split-open {:ru "Разделить тему…" :de "Thema aufteilen…" :en "Split the topic…"}
   :ui/split-heading {:ru "Разделить тему" :de "Thema aufteilen" :en "Split the topic"}
   :ui/split-hint {:ru "Одна тема станет несколькими. Материалы и вопросы уйдут туда, куда вы их отправите; попытки учеников идут за своими вопросами, так что их история сохранится."
                   :de "Aus einem Thema werden mehrere. Materialien und Fragen gehen dorthin, wohin Sie sie schicken; die Versuche der Lernenden folgen ihren Fragen, ihre Geschichte bleibt erhalten."
                   :en "One topic becomes several. Material and questions go where you send them; learners' attempts follow their questions, so their record is kept."}
   :ui/split-add-row {:ru "+ ещё тема" :de "+ weiteres Thema" :en "+ another topic"}
   :ui/split-assign {:ru "Куда что идёт" :de "Was wohin geht" :en "What goes where"}
   :ui/split-inactive-first {:ru "Убранные материалы и снятые вопросы уйдут в первую тему." :de "Entfernte Materialien und zurückgezogene Fragen gehen ins erste Thema." :en "Removed material and retired questions go to the first topic."}
   :ui/split-edges-dropped {:ru "Связи старой темы не переносятся, нарисуйте их заново: " :de "Die Verknüpfungen des alten Themas werden nicht übernommen, zeichnen Sie sie neu: " :en "The old topic's links are not carried over, redraw them: "}
   :ui/split-id-taken {:ru "Тема «{id}» уже есть в графе — назовите иначе." :de "Das Thema „{id}“ gibt es schon — anders benennen." :en "A topic “{id}” already exists — name it differently."}
   :ui/split-dup {:ru "Две новые темы называются одинаково." :de "Zwei neue Themen heißen gleich." :en "Two new topics have the same name."}
   :ui/split-save {:ru "Разделить" :de "Aufteilen" :en "Split"}
   :ui/split-done {:ru "Тема разделена на {n}" :de "Thema in {n} aufgeteilt" :en "Topic split into {n}"}
   :ui/deprecate {:ru "Пометить устаревшей" :de "Als veraltet markieren" :en "Mark deprecated"}
   :ui/deprecated-done {:ru "Тема помечена устаревшей" :de "Thema als veraltet markiert" :en "Topic marked deprecated"}
   :ui/deprecated-note {:ru "Устарела: остаётся на карте и в истории, в курсы больше не публикуется." :de "Veraltet: bleibt auf der Karte und in der Historie, wird nicht mehr in Kurse veröffentlicht." :en "Deprecated: kept on the map and in history, no longer published in courses."}
   :ui/publish-blocked-deprecated {:ru "Устаревшие темы не публикуются: {list}." :de "Veraltete Themen werden nicht veröffentlicht: {list}." :en "Deprecated topics are not published: {list}."}
   :ui/error-bad-split {:ru "Разделение не прошло: {detail}" :de "Aufteilen abgelehnt: {detail}" :en "Split refused: {detail}"}
   :ui/error-missing {:ru "Этого уже нет в графе: {detail}" :de "Das gibt es im Graphen nicht mehr: {detail}" :en "That is no longer in the graph: {detail}"}
   :ui/split-why-fewer-than-two {:ru "нужно хотя бы две темы" :de "mindestens zwei Themen nötig" :en "at least two topics are needed"}
   :ui/split-why-duplicate-ids {:ru "две темы с одним именем" :de "zwei Themen mit demselben Namen" :en "two topics with one name"}
   :ui/split-why-id-taken {:ru "такая тема уже есть" :de "dieses Thema gibt es schon" :en "such a topic already exists"}
   :ui/split-why-blank-title {:ru "у темы нет названия" :de "einem Thema fehlt der Name" :en "a topic has no title"}
   :ui/split-why-unknown-node-type {:ru "тип узла не из онтологии" :de "Knotentyp nicht in der Ontologie" :en "node type not in the ontology"}
   :ui/split-why-item-unassigned {:ru "не каждому вопросу назначена тема" :de "nicht jeder Frage ist ein Thema zugewiesen" :en "not every question has a topic"}
   :ui/split-why-object-unassigned {:ru "не каждому материалу назначена тема" :de "nicht jedem Material ist ein Thema zugewiesen" :en "not every piece of material has a topic"}
   ;; --- the two hats + the course catalog ---
   :ui/hat-author {:ru "Автор" :de "Autor" :en "Author"}
   :ui/hat-learn {:ru "Учиться"
                  :de "Lernen"
                  :en "Learn"}
   :ui/courses {:ru "Курсы" :de "Kurse" :en "Courses"}
   :ui/cat-search {:ru "Поиск по курсам и темам" :de "Kurse und Themen durchsuchen" :en "Search courses and topics"}
   :ui/cat-none {:ru "Курсов пока нет. Курс собирают на любом графе с узлами: откройте граф и выберите «Новый курс» в меню."
                 :de "Noch keine Kurse. Ein Kurs entsteht auf jedem Graphen mit Knoten: Graph öffnen und im Menü „Neuer Kurs“ wählen."
                 :en "No courses yet. A course is made on any graph with nodes: open a graph and choose «New course» in the menu."}
   :ui/cat-state-new {:ru "не начат" :de "nicht begonnen" :en "not started"}
   :ui/cat-state-open {:ru "идёт" :de "läuft" :en "in progress"}
   :ui/cat-state-passed {:ru "сдан" :de "bestanden" :en "passed"}
   :ui/cat-fresh {:ru "Тем в курсе вместе с нужными заранее: {m}. Диагностика вычтет то, что вы уже знаете."
                  :de "{m} Themen samt den vorausgesetzten. Die Diagnose zieht ab, was Sie schon können."
                  :en "Topics in the course, with those needed first: {m}. The diagnostic subtracts what you already know."}
   ;; counted: «на 1 тему», «на 4 темы», «на 5 тем» (learning review 2026-11-20 B3)
   :ui/cat-credit-1 {:ru "Короче на {n} тему: вы уже доказали её в другом курсе. Осталось {left} из {m}."
                     :de "Um {n} Thema kürzer: Sie haben es in einem anderen Kurs bereits bewiesen. Es bleiben {left} von {m}."
                     :en "Shorter by {n} topic: you already proved it in another course. {left} of {m} left."}
   :ui/cat-credit-2 {:ru "Короче на {n} темы: вы уже доказали их в другом курсе. Осталось {left} из {m}."
                     :de "Um {n} Themen kürzer: Sie haben sie in einem anderen Kurs bereits bewiesen. Es bleiben {left} von {m}."
                     :en "Shorter by {n} topics: you already proved them in another course. {left} of {m} left."}
   :ui/cat-credit-5 {:ru "Короче на {n} тем: вы уже доказали их в другом курсе. Осталось {left} из {m}."
                     :de "Um {n} Themen kürzer: Sie haben sie in einem anderen Kurs bereits bewiesen. Es bleiben {left} von {m}."
                     :en "Shorter by {n} topics: you already proved them in another course. {left} of {m} left."}
   :ui/cat-progress {:ru "закрыто тем: {n} из {m} · раунд {r}"
                     :de "{n} von {m} {m|Thema|Themen} geschlossen · Runde {r}"
                     :en "{n} of {m} {m|topic|topics} closed · round {r}"}
   :ui/cat-passed {:ru "сдан с результатом {pct}%" :de "bestanden mit {pct}%" :en "passed with {pct}%"}
   :ui/cat-start {:ru "Начать" :de "Starten" :en "Start"}
   :ui/cat-continue {:ru "Продолжить" :de "Fortsetzen" :en "Continue"}
   :ui/cat-threshold {:ru "порог {n}%" :de "Schwelle {n}%" :en "pass mark {n}%"}
   :ui/cat-graph-title {:ru "Граф, в котором живёт курс" :de "Der Graph, in dem der Kurs liegt" :en "The graph this course lives in"}
   :ui/cat-history {:ru "Прошлые сессии" :de "Frühere Sitzungen" :en "Past sessions"}
   :ui/source-code {:ru "Исходный код" :de "Quellcode" :en "Source code"}
   :ui/show-tour {:ru "Показать тур" :de "Tour zeigen" :en "Show the tour"}
   ;; --- closed vocabularies (i18n/enum-label) ---
   :ui/level-novice {:ru "новичок" :de "Einsteiger" :en "novice"}
   :ui/level-apprentice {:ru "практик" :de "Fortgeschritten" :en "apprentice"}
   :ui/level-professional {:ru "профессионал" :de "Profi" :en "professional"}
   :ui/okind-explanation {:ru "объяснение" :de "Erklärung" :en "explanation"}
   :ui/okind-worked-example {:ru "разбор примера" :de "durchgerechnetes Beispiel" :en "worked example"}
   :ui/okind-diagram {:ru "схема" :de "Schaubild" :en "diagram"}
   :ui/okind-video {:ru "видео" :de "Video" :en "video"}
   :ui/okind-audio {:ru "аудио" :de "Audio" :en "audio"}
   :ui/okind-interactive {:ru "интерактив" :de "interaktiv" :en "interactive"}
   :ui/okind-reading {:ru "чтение" :de "Lektüre" :en "reading"}
   :ui/ikind-single-choice {:ru "один верный ответ" :de "eine richtige Antwort" :en "single choice"}
   :ui/ikind-multi-choice {:ru "несколько ответов" :de "mehrere Antworten" :en "multiple choice"}
   :ui/ikind-order {:ru "порядок" :de "Reihenfolge" :en "ordering"}
   :ui/ikind-match {:ru "соответствие" :de "Zuordnung" :en "matching"}
   :ui/ikind-cloze {:ru "пропуск в тексте" :de "Lückentext" :en "fill the blank"}
   :ui/ikind-numeric {:ru "число" :de "Zahl" :en "numeric"}
   :ui/ikind-scenario {:ru "сценарий" :de "Szenario" :en "scenario"}
   :ui/ikind-explain-back {:ru "объясните сами" :de "selbst erklären" :en "explain back"}
   :ui/ikind-exercise {:ru "упражнение с запуском" :de "Übung mit Ausführung" :en "runnable exercise"}
   :ui/exercise-solution {:ru "Эталонное решение" :de "Musterlösung" :en "Reference solution"}
   :ui/exercise-check-output {:ru "сверить вывод с эталоном" :de "Ausgabe mit der Musterlösung vergleichen" :en "compare output with the reference"}
   :ui/exercise-check-assert {:ru "скрытые проверки (assert)" :de "versteckte Prüfungen (assert)" :en "hidden checks (assert)"}
   :ui/exercise-py-setup-placeholder {:ru "Подготовка (необязательно): данные, импорты — выполняется перед кодом ученика" :de "Vorbereitung (optional): Daten, Importe — läuft vor dem Code des Lernenden" :en "Setup (optional): data, imports — runs before the learner's code"}
   :ui/exercise-test-placeholder {:ru "Скрытые проверки: assert … — ученик их не видит" :de "Versteckte Prüfungen: assert … — der Lernende sieht sie nicht" :en "Hidden checks: assert … — the learner never sees them"}
   :ui/exercise-no-output {:ru "Эталонное решение ничего не выводит — сверять не с чем." :de "Die Musterlösung gibt nichts aus — es gibt nichts zu vergleichen." :en "The reference solution prints nothing, so there is nothing to compare."}
   :ui/exercise-accepts-wrong {:ru "Принимает неверный ответ: " :de "Akzeptiert eine falsche Antwort: " :en "Accepts a wrong answer: "}
   :ui/budget-spent {:ru "Дневной лимит ассистента исчерпан ({used} из {budget} единиц текста) — запрос не отправлен. Поднимите лимит в Настройках или продолжите завтра." :de "Das Tageslimit des Assistenten ist erreicht ({used} von {budget} Texteinheiten) — die Anfrage wurde nicht gesendet. Erhöhen Sie das Limit in den Einstellungen oder machen Sie morgen weiter." :en "The assistant's daily limit is spent ({used} of {budget} units of text) — the request was not sent. Raise the limit in Settings or continue tomorrow."}
   :ui/budget-unrecorded {:ru "Расход не удаётся записать — хранилище браузера заполнено. Освободите место (удалите ненужный граф) — до тех пор вызовы ИИ-модели остановлены." :de "Der Verbrauch lässt sich nicht speichern — der Browserspeicher ist voll. Schaffen Sie Platz (löschen Sie einen nicht benötigten Graphen) — bis dahin sind Aufrufe des KI-Modells gestoppt." :en "Usage cannot be recorded — the browser storage is full. Free some space (delete a graph you do not need); until then AI model calls are stopped."}
   :ui/budget-corrupt {:ru "Запись дневного лимита ассистента повреждена, поэтому лимит считается исчерпанным — запрос не отправлен. Сохраните лимит в Настройках; повреждённый счёт дня также обнулится в следующие сутки UTC." :de "Der Eintrag des Tageslimits des Assistenten ist beschädigt, daher gilt das Limit als erreicht — die Anfrage wurde nicht gesendet. Speichern Sie ein Limit in den Einstellungen; ein beschädigter Tageszähler setzt sich außerdem am nächsten UTC-Tag zurück." :en "The assistant's daily limit record is damaged, so the limit counts as spent — the request was not sent. Save a limit in Settings; a damaged day's count also clears at the next UTC day."}
   :ui/budget-heading {:ru "Дневной лимит ассистента" :de "Tageslimit des Assistenten" :en "The assistant's daily limit"}
   :ui/budget-usage {:ru "Сегодня ассистент использовал {used} из {budget} (единиц текста) · запросов: {calls}" :de "Heute hat der Assistent {used} von {budget} verbraucht (Texteinheiten) · Anfragen: {calls}" :en "Today the assistant used {used} of {budget} (units of text) · requests: {calls}"}
   :ui/server-cap-usage {:ru "На этом сервере, у всех вместе: сегодня {used} из {cap} (единиц текста) · обновится в 00:00 UTC" :de "Auf diesem Server, alle zusammen: heute {used} von {cap} (Texteinheiten) · setzt sich um 00:00 UTC zurück" :en "On this server, everyone together: {used} of {cap} today (units of text) · resets at 00:00 UTC"}
   :ui/server-cap-spent {:ru "Дневной лимит ассистента на этом сервере исчерпан — он обновится в 00:00 UTC. Запрос не отправлен." :de "Das Tageslimit des Assistenten auf diesem Server ist aufgebraucht — es setzt sich um 00:00 UTC zurück. Die Anfrage wurde nicht gesendet." :en "Today's limit for the assistant on this server is used up — it resets at 00:00 UTC. The request was not sent."}
   :ui/server-cap-unreadable {:ru "Сервер не может прочитать свой счёт дневного лимита ассистента, поэтому запросы остановлены. Сообщите администратору сервера." :de "Der Server kann seinen Zähler des Tageslimits des Assistenten nicht lesen, daher sind Anfragen gestoppt. Wenden Sie sich an den Betreiber des Servers." :en "The server cannot read its count of the assistant's daily limit, so requests are stopped. Tell the server's operator."}
   :ui/exercise-empty-passes {:ru "Пустой ответ уже даёт ожидаемый вывод — его печатает подготовка. Тогда засчитается что угодно: пусть результат печатает решение." :de "Eine leere Antwort ergibt schon die erwartete Ausgabe — die Vorbereitung druckt sie. Dann zählt alles: Lassen Sie die Lösung das Ergebnis ausgeben." :en "An empty answer already produces the expected output — the setup prints it. Then anything would pass: let the solution print the result."}
   :ui/exercise-vacuous {:ru "Скрытые проверки проходят и без ответа — тогда засчитается что угодно. Проверьте то, что должен написать ученик." :de "Die versteckten Prüfungen bestehen auch ohne Antwort — dann zählt alles. Prüfen Sie, was der Lernende schreiben soll." :en "The hidden checks pass with no answer at all, so anything would count. Check what the learner has to write."}
   :ui/exercise-task-placeholder {:ru "Задача: что должен вернуть запрос" :de "Aufgabe: was die Abfrage liefern soll" :en "Task: what the query should return"}
   :ui/exercise-setup-placeholder {:ru "Данные (SQL): create table …; insert into …" :de "Daten (SQL): create table …; insert into …" :en "Data (SQL): create table …; insert into …"}
   :ui/exercise-ordered {:ru "Порядок строк важен (задача просит сортировку)" :de "Zeilenreihenfolge zählt (die Aufgabe verlangt eine Sortierung)" :en "Row order matters (the task asks for a sort)"}
   :ui/exercise-checking {:ru "Проверяем решение…" :de "Lösung wird geprüft…" :en "Checking the solution…"}
   :ui/exercise-setup-failed {:ru "Подготовка не выполняется: " :de "Die Vorbereitung läuft nicht: " :en "The setup does not run: "}
   :ui/exercise-solution-failed {:ru "Решение не выполняется: " :de "Die Lösung läuft nicht: " :en "The solution does not run: "}
   :ui/exercise-empty {:ru "Решение возвращает пустой результат — тогда засчитается любой запрос, который ничего не вернёт. Добавьте данные или измените задачу." :de "Die Lösung liefert kein Ergebnis — dann zählt jede Abfrage, die nichts liefert. Ergänzen Sie Daten oder ändern Sie die Aufgabe." :en "The solution returns no rows, so any query that returns nothing would pass. Add data or change the task."}
   ;; --- tours (tour.cljs) ---
   :tour/next {:ru "Дальше" :de "Weiter" :en "Next"}
   :tour/prev {:ru "Назад" :de "Zurück" :en "Back"}
   :tour/done {:ru "Готово" :de "Fertig" :en "Done"}
   :ui/tracker-open {:ru "Какие темы ещё не готовы" :de "Welche Themen noch nicht bereit sind" :en "Which topics are not ready yet"}
   :ui/tracker-missing {:ru "Ещё не готовы к публикации:" :de "Noch nicht veröffentlichbar:" :en "Not ready to publish yet:"}
   :learn/intro-length {:ru "Диагностика — вопросов не больше {n}, по одному на тему."
                        :de "Die Diagnose: bis zu {n} {n|Frage|Fragen}, eine pro Thema."
                        :en "The diagnostic: up to {n} {n|question|questions}, one per topic."}
   :ui/layout-to-free {:ru "Свободная раскладка" :de "Freie Anordnung" :en "Free layout"}
   :ui/layout-to-layers {:ru "Раскладка по связи «требует»: основы слева"
                         :de "Nach „setzt voraus“: Grundlagen links"
                         :en "Laid out by «requires»: foundations on the left"}
   :ui/olink-example-of {:ru "пример к" :de "Beispiel zu" :en "example of"}
   :ui/olink-simpler-of {:ru "проще, чем" :de "einfacher als" :en "simpler version of"}
   :ui/olink-follows {:ru "читать после" :de "lesen nach" :en "read after"}
   :ui/link-add {:ru "связать с другим материалом" :de "mit anderem Material verknüpfen" :en "link to other material"}
   :ui/link-save {:ru "Связать" :de "Verknüpfen" :en "Link"}
   :learn/simpler {:ru "Объяснить проще" :de "Einfacher erklären" :en "Explain more simply"}
   :learn/simpler-hide {:ru "Скрыть упрощённое" :de "Vereinfachung ausblenden" :en "Hide the simpler version"}
   :learn/example-tag {:ru "пример к материалу выше" :de "Beispiel zum Material oben" :en "example of the material above"}
   :ui/legend {:ru "Что значат цвета и значки" :de "Was Farben und Symbole bedeuten" :en "What the colours and glyphs mean"}
   :tour/progress {:ru "{{current}} из {{total}}" :de "{{current}} von {{total}}" :en "{{current}} of {{total}}"}
   :tour/map-t {:ru "Карта знаний" :de "Die Wissenskarte" :en "The knowledge map"}
   :tour/map {:ru "Каждый круг — одна маленькая проверяемая тема; стрелка ведёт к теме, без которой не обойтись. Тяните темы, колесо и щипок — масштаб, пустое место — панорама. Один тап выделяет тему, второй тап по выделенной — открывает её."
              :de "Jeder Kreis ist ein kleines, prüfbares Thema; der Pfeil zeigt auf das Thema, das es voraussetzt. Themen ziehen, Rad und Pinch zoomen, freie Fläche schwenkt. Ein Tipp wählt ein Thema aus, ein zweiter auf das ausgewählte öffnet es."
              :en "Every circle is one small testable topic; the arrow points at the topic it needs first. Drag topics, wheel and pinch zoom, empty space pans. One tap selects a topic, a second tap on the selected one opens it."}
   :tour/legend-t {:ru "Цвета и значки" :de "Farben und Symbole" :en "Colours and glyphs"}
   :tour/legend {:ru "Зелёная тема с листом — готова к публикации (1 материал + 3 вопроса). Коричневая с карандашом — принята, наполняется. С плюсом — пока пустая. Янтарная с часами — источник изменился, нужна проверка. Пунктирное кольцо — предложение ассистента, ещё не принято."
                 :de "Grün mit Blatt: veröffentlichbar (1 Material + 3 Fragen). Braun mit Stift: angenommen, wird gefüllt. Mit Plus: noch leer. Bernstein mit Uhr: Quelle geändert, Prüfung nötig. Gestrichelter Ring: Vorschlag des Assistenten, noch nicht angenommen."
                 :en "Green with a sheet: ready to publish (1 material + 3 questions). Brown with a pencil: accepted, being filled. With a plus: still empty. Amber with a clock: its source changed, needs review. Dashed ring: an assistant proposal, not yet accepted."}
   :tour/course-t {:ru "Курс" :de "Kurs" :en "Course"}
   :tour/course {:ru "Соберите курс из целей с уровнями — и пройдите его сами кнопкой «Пройти курс»." :de "Stellen Sie einen Kurs aus Zielen mit Niveaus zusammen — und absolvieren Sie ihn selbst." :en "Compose a course from targets with levels — and take it yourself from the course panel."}
   :tour/chat-t {:ru "Ассистент" :de "Assistent" :en "Assistant"}
   :tour/chat {:ru "Бросьте текст или PDF — ассистент предложит темы и связи карточками. Ничего не попадает в граф без вашего принятия." :de "Text oder PDF hineingeben — der Assistent schlägt Themen und Verknüpfungen als Karten vor. Nichts landet ohne Ihre Annahme im Graphen." :en "Drop text or a PDF — the assistant proposes topics and links as cards. Nothing enters the graph without your accept."}
   :tour/views-t {:ru "Виды" :de "Ansichten" :en "Views"}
   :tour/views {:ru "Сохранённые способы смотреть на граф: щелчок открывает вид, «⋯» — закрепить для всех, переименовать, удалить. У каждого вида своя ссылка — её можно переслать." :de "Gespeicherte Blickwinkel auf den Graphen: ein Klick öffnet die Ansicht, „⋯“ — für alle anheften, umbenennen, löschen. Jede Ansicht hat ihren eigenen Link zum Weitergeben." :en "Saved ways of looking at the graph: a click opens a view, «⋯» pins it for everyone, renames, deletes. Each view has its own link to share."}
   :tour/node-menu-t {:ru "Меню узла" :de "Knotenmenü" :en "The node menu"}
   :tour/node-menu {:ru "Правый клик по узлу или значок у выделенного: только он, соседи, путь к другому, скрыть. Карта становится черновиком вида — сохраните его кнопкой вверху или попросите ассистента." :de "Rechtsklick auf einen Knoten oder das Symbol am ausgewählten: nur er, Nachbarn, Pfad zu einem anderen, ausblenden. Die Karte wird zum Entwurf einer Ansicht — oben speichern oder den Assistenten bitten." :en "Right-click a node, or the chip on the selected one: only it, its neighbours, a path to another, hide. The map becomes a draft view — save it from the bar above, or ask the assistant."}
   :tour/hubs-t {:ru "Самые связанные" :de "Am stärksten verbunden" :en "Most connected"}
   :tour/hubs {:ru "Внизу списка видов — «Самые связанные», центры большого графа. Щелчок — звёздная система вокруг темы. На карте щелчок только выделяет; «Центр здесь» в меню темы строит систему вокруг неё. «+N» раскрывает скрытое рядом, «−» сворачивает обратно." :de "Unten in der Liste der Ansichten: „Am stärksten verbunden“, die Zentren eines großen Graphen. Ein Klick baut das Sternsystem um das Thema. Auf der Karte wählt ein Klick nur aus; „Hier zentrieren“ im Menü eines Themas baut das System darum. „+N“ klappt Verborgenes daneben auf, „−“ klappt es wieder zu." :en "At the bottom of the views list: «Most connected», the centres of a big graph. A click builds the star system round a topic. On the map a click only selects; «Centre here» in a topic's menu builds the system round it. «+N» opens what is hidden beside it, «−» folds it back."}
   :tour/levels-t {:ru "Уровни" :de "Ebenen" :en "Levels"}
   :tour/levels {:ru "Звёздная система, галактика, вселенная: отдаляйте колесом — карта поднимается на уровень, Escape — обратно." :de "Sternsystem, Galaxie, Universum: mit dem Mausrad herauszoomen wechselt die Ebene, Escape geht zurück." :en "Star system, galaxy, universe: zoom out with the wheel to go up a level, Escape to come back."}
   ;; the map tour outside learning: a data graph on an ontology, an ontology graph
   :tour/data-map-t {:ru "Граф" :de "Der Graph" :en "The graph"}
   :tour/data-map {:ru "Каждый круг — узел какого-то типа, цвет — его тип. Стрелка — связь, подпись говорит, какая; читается от начала к концу. Тяните узлы, колесо и щипок — масштаб, пустое место — панорама. Один тап выделяет узел, второй — открывает его: поля, связи, свойства."
                   :de "Jeder Kreis ist ein Knoten eines Typs, die Farbe ist sein Typ. Ein Pfeil ist eine Verknüpfung, ihre Beschriftung sagt, welche; gelesen vom Anfang zum Ende. Knoten ziehen, Mausrad und Zwei-Finger-Zoom skalieren, leere Fläche verschiebt. Ein Tipp wählt einen Knoten, ein zweiter öffnet ihn: Felder, Verknüpfungen, Eigenschaften."
                   :en "Every circle is a node of some type; its colour is its type. An arrow is a link, its label says which; read from its start to its end. Drag nodes; wheel and pinch zoom, empty space pans. One tap selects a node, a second opens it: fields, links, properties."}
   :tour/data-legend-t {:ru "Легенда" :de "Legende" :en "The legend"}
   :tour/data-legend {:ru "Какой цвет у какого типа и какие связи есть в онтологии графа — здесь, одним нажатием." :de "Welche Farbe zu welchem Typ gehört und welche Verknüpfungen die Ontologie des Graphen kennt — hier, mit einem Tipp." :en "Which colour is which type, and which links the graph's ontology has — here, one tap away."}
   :tour/onto-map-t {:ru "Онтология" :de "Die Ontologie" :en "The ontology"}
   :tour/onto-map {:ru "Это онтология: каждый круг — тип, линия между двумя типами — связь, которая может соединять их узлы. Графы на этой онтологии берут из неё свои типы и связи." :de "Das ist eine Ontologie: Jeder Kreis ist ein Typ, eine Linie zwischen zwei Typen eine Verknüpfung, die ihre Knoten verbinden kann. Graphen auf dieser Ontologie übernehmen ihre Typen und Verknüpfungen." :en "This is an ontology: every circle is a type, a line between two types a link that may join their nodes. Graphs on this ontology take their types and links from it."}
   :tour/onto-legend-t {:ru "Поля типа" :de "Felder eines Typs" :en "A type's fields"}
   :tour/onto-legend {:ru "Откройте тип — в его окне поля, которые есть у каждого узла этого типа, их значения и обязательность, и правила его связей."
                      :de "Öffnen Sie einen Typ — in seinem Fenster stehen die Felder jedes Knotens dieses Typs, ihre Werte und Pflichtangaben und die Regeln seiner Verknüpfungen."
                      :en "Open a type: its window holds the fields every node of that type has, their values and which are required, and the rules of its links."}
   :tour/hats-t {:ru "Две роли" :de "Zwei Rollen" :en "Two hats"}
   :tour/hats {:ru "«Автор» — карта, где курсы создают. «Обучение» — каталог, где их проходят: прогресс, поиск по темам и ваши прошлые сессии."
               :de "„Autor“ ist die Karte, auf der Kurse entstehen. „Lernen“ ist der Katalog, in dem man sie absolviert: Fortschritt, Themensuche und Ihre früheren Sitzungen."
               :en "“Author” is the map where courses are made. “Learning” is the catalog where they are taken: progress, topic search and your past sessions."}
   ;; --- intake-cards tour ---
   :ctour/cards-t {:ru "Карточки-предложения" :de "Vorschlagskarten" :en "Proposal cards"}
   :ctour/cards {:ru "Ассистент ничего не добавляет сам: каждая тема, связь и вопрос — карточка. На карте они видны пунктирными призраками." :de "Der Assistent fügt nichts selbst hinzu: jedes Thema, jede Verknüpfung, jede Frage ist eine Karte. Auf der Karte erscheinen sie als gestrichelte Geister." :en "The assistant adds nothing itself: every topic, link and question is a card. On the map they appear as dashed ghosts."}
   :ctour/accept-t {:ru "Принять или отклонить" :de "Annehmen oder verwerfen" :en "Accept or discard"}
   :ctour/accept {:ru "Принятое становится частью графа; отклонённое не вернётся при повторной загрузке того же материала." :de "Angenommenes wird Teil des Graphen; Verworfenes kommt beim erneuten Einlesen desselben Materials nicht wieder." :en "Accepted becomes part of the graph; discarded will not come back when the same material is ingested again."}
   :ctour/more-t {:ru "Продолжайте" :de "Weiter so" :en "Keep going"}
   :ctour/more {:ru "Скормите следующий документ или спросите — контекст беседы сохраняется между визитами." :de "Das nächste Dokument hineingeben oder nachfragen — der Gesprächskontext bleibt über Besuche erhalten." :en "Feed the next document or ask a question — the chat is kept across visits."}
   ;; --- learn tour ---
   :ltour/feed-t {:ru "Учебная лента" :de "Der Lernfeed" :en "The learning feed"}
   :ltour/feed {:ru "Курс идёт лентой: рассказ, материалы и карточки с вопросами. Всё пройденное остаётся выше." :de "Der Kurs läuft als Feed: Erzählung, Materialien und Fragekarten. Alles Erledigte bleibt oben stehen." :en "The course runs as a feed: narration, materials and question cards. Everything done stays above."}
   :ltour/check-t {:ru "Вопрос" :de "Frage" :en "Question"}
   :ltour/check {:ru "Живая карточка всегда последняя; отвеченные гаснут, но остаются в ленте." :de "Die aktive Karte ist immer die letzte; beantwortete werden grau, bleiben aber im Feed." :en "The live card is always the last one; answered cards grey out but stay in the feed."}
   :ltour/locked-t {:ru "Проверки — без ассистента" :de "Prüfungen ohne Assistent" :en "Checks without the assistant"}
   :ltour/locked {:ru "В диагностике и на итоговой ассистент выключен — это ваша работа. Между проверками он открыт." :de "In Diagnose und Abschlussprüfung ist der Assistent aus — das ist Ihre Arbeit. Zwischen den Prüfungen ist er offen." :en "In the diagnostic and the final the assistant is off — this is your own work. Between checks it is open."}
   :ltour/tutor-t {:ru "Ассистент"
                   :de "Der Assistent"
                   :en "The assistant"}
   :ltour/tutor {:ru "На шагах обучения спрашивайте здесь: объяснит иначе, приведёт пример. Ответы на проверку не выдаёт." :de "Bei den Lernschritten hier fragen: erklärt anders, bringt Beispiele. Die Prüfungsantworten verrät er nicht." :en "During learning steps ask here: it explains another way, gives examples. It never gives away the check."}
   :ltour/restart-t {:ru "Начать заново" :de "Neu beginnen" :en "Start over"}
   :ltour/restart {:ru "Текущая сессия уйдёт в историю — любую прошлую можно открыть из поиска (Ctrl+K)." :de "Die aktuelle Sitzung wandert in die Historie — jede frühere lässt sich über die Suche (Strg+K) öffnen." :en "The current session goes to history — reopen any past one from search (Ctrl+K)."}
   :ui/republish {:ru "Издать обновление ({n})" :de "Update veröffentlichen ({n})" :en "Publish update ({n})"}
   :ui/republish-none {:ru "Обновлений нет" :de "Keine Änderungen" :en "No changes to publish"}
   :ui/republish-hint {:ru "Изменений после публикации: {n}. Пока они не изданы, учащиеся видят прежнюю версию."
                       :de "Änderungen seit der Veröffentlichung: {n}. Bis sie erscheinen, sehen Lernende die alte Fassung."
                       :en "Changes since publishing: {n}. Until they are released, learners see the previous version."}
   :ui/republished {:ru "Издано изменений: {n} — их видят новые учащиеся"
                    :de "Veröffentlicht: {n} {n|Änderung|Änderungen}, sichtbar für neue Lernende"
                    :en "Published: {n} {n|change|changes}, now visible to new learners"}
   :ui/take-course {:ru "Пройти курс" :de "Kurs absolvieren" :en "Take the course"}
   ;; --- the learner loop (learn.cljs) ---
   :learn/intro {:ru "Сначала диагностика по целям курса ({n}) и темам, без которых они не обходятся. Потом — только то, чего не хватает, и итоговая проверка."
                 :de "Zuerst eine Diagnose über die Kursziele ({n}) und die Themen, die sie voraussetzen. Dann nur das, was fehlt — und die Abschlussprüfung."
                 :en "First a diagnostic over the course's targets ({n}) and the topics they need first. Then only what is missing, and a final check."}
   ;; two starts: check first, or — new to the topic — no check (the owner, 2026-12-09)
   :learn/start-check {:ru "Сначала проверить, что я знаю" :de "Erst prüfen, was ich schon kann" :en "Check what I know first"}
   :learn/start-new {:ru "Тема для меня новая — начать с начала" :de "Das ist neu für mich — von vorn beginnen" :en "I'm new to this — start from the beginning"}
   :learn/start-new-lead {:ru "Без проверки: все темы по порядку, в конце — итоговая проверка."
                          :de "Ohne Prüfung: alle Themen der Reihe nach, am Ende die Abschlussprüfung."
                          :en "No check first: every topic in order, the final check at the end."}
   :learn/plan-no-check {:ru "Вы начали без проверки — в плане всё по порядку, с самого начала."
                         :de "Sie haben ohne Prüfung begonnen — im Plan steht alles der Reihe nach, von Anfang an."
                         :en "You started without a check — the plan holds everything in order, from the very beginning."}
   :learn/plan-check-stopped {:ru "Проверку вы остановили: отвеченное засчитано, остальное — в плане."
                              :de "Sie haben die Prüfung beendet: Beantwortetes zählt, der Rest steht im Plan."
                              :en "You stopped the check: what you answered counts, the rest is in the plan."}
   :learn/dont-know {:ru "Этого я пока не знаю" :de "Das weiß ich noch nicht" :en "I don't know this yet"}
   :learn/stop-check {:ru "Остановить проверку и начать учиться" :de "Prüfung beenden und mit dem Lernen beginnen" :en "Stop the check and start learning"}
   :learn/offer-new {:ru "Похоже, тема для вас новая — начать учиться с самого начала?"
                     :de "Das scheint neu für Sie zu sein — mit dem Lernen von vorn beginnen?"
                     :en "This looks new to you — start learning from the beginning?"}
   :learn/offer-new-yes {:ru "Да, начать учиться" :de "Ja, mit dem Lernen beginnen" :en "Yes, start learning"}
   :learn/offer-new-no {:ru "Нет, продолжить проверку" :de "Nein, weiter prüfen" :en "No, go on with the check"}
   :learn/round {:ru "раунд {n}" :de "Runde {n}" :en "round {n}"}
   ;; the folded feed and the header's progress (learning review 2026-11-20 D1)
   :learn/fold-diagnostic {:ru "Диагностика · верно {ok} из {n}" :de "Diagnose · {ok} von {n} richtig" :en "Diagnostic · {ok} of {n} right"}
   :learn/fold-plan-1 {:ru "План · {n} тема" :de "Plan · {n} Thema" :en "Plan · {n} topic"}
   :learn/fold-plan-2 {:ru "План · {n} темы" :de "Plan · {n} Themen" :en "Plan · {n} topics"}
   :learn/fold-plan-5 {:ru "План · {n} тем" :de "Plan · {n} Themen" :en "Plan · {n} topics"}
   :learn/fold-topic {:ru "{title} · верно {ok} из {n}" :de "{title} · {ok} von {n} richtig" :en "{title} · {ok} of {n} right"}
   :learn/fold-final-passed {:ru "Итоговая проверка · {ok} из {n} ({pct}%) — сдано" :de "Abschlussprüfung · {ok} von {n} ({pct} %) — bestanden" :en "Final check · {ok} of {n} ({pct}%) — passed"}
   :learn/fold-final-failed {:ru "Итоговая проверка · {ok} из {n} ({pct}%) — не сдано" :de "Abschlussprüfung · {ok} von {n} ({pct} %) — nicht bestanden" :en "Final check · {ok} of {n} ({pct}%) — not passed"}
   :learn/fold-final-open {:ru "Итоговая проверка" :de "Abschlussprüfung" :en "Final check"}
   :learn/intro-targets {:ru "Что в курсе" :de "Was der Kurs umfasst" :en "What the course covers"}
   :learn/restart-yes {:ru "Начать заново" :de "Neu beginnen" :en "Start over"}
   :learn/head-diagnostic {:ru "диагностика" :de "Diagnose" :en "diagnostic"}
   :learn/head-plan {:ru "план" :de "Plan" :en "plan"}
   :learn/head-learn {:ru "тема {n} из {m}" :de "Thema {n} von {m}" :en "topic {n} of {m}"}
   :learn/head-final {:ru "итоговая проверка" :de "Abschlussprüfung" :en "final check"}
   :learn/head-result {:ru "итог" :de "Ergebnis" :en "result"}
   :learn/abandon {:ru "Оставить этот прогон" :de "Diesen Durchlauf verlassen" :en "Leave this run"}
   :learn/restart {:ru "Начать заново" :de "Neu beginnen" :en "Start over"}
   :learn/restart-confirm {:ru "Начать курс заново? Текущая сессия останется в истории, ответы — в журнале."
                           :de "Kurs neu beginnen? Die aktuelle Sitzung bleibt in der Historie, die Antworten im Protokoll."
                           :en "Start the course over? The current session stays in history, the answers in the log."}
   ;; a run pinned to an older publication, while the author retired topics in it
   :learn/retired-note {:ru "Автор с тех пор вывел из обращения: {list}. Вы проходите версию курса, на которой начали; когда выйдет новая, следующий раунд начнётся по ней."
                        :de "Der Autor hat inzwischen ausgemustert: {list}. Sie lernen die Kursversion, mit der Sie begonnen haben; erscheint eine neue, beginnt die nächste Runde mit ihr."
                        :en "The author has since retired: {list}. You are on the course version you started with; once a new one is published, your next round starts on it."}
   :learn/retired-newer {:ru "Автор с тех пор вывел из обращения: {list} — и опубликовал новую версию курса. Этот раунд идёт по версии, на которой вы начали; следующий (или «Начать заново» сейчас) — по новой."
                         :de "Der Autor hat inzwischen ausgemustert: {list} — und eine neue Kursversion veröffentlicht. Diese Runde bleibt auf der Version, mit der Sie begonnen haben; die nächste (oder „Neu beginnen“ jetzt) läuft auf der neuen."
                         :en "The author has since retired: {list} — and published a new version of the course. This round stays on the version you started with; the next one (or “Start over” now) runs on the new one."}
   :learn/topic-closed {:ru "Тема «{title}» закрыта." :de "Thema „{title}“ abgeschlossen." :en "Topic “{title}” closed."}
   :learn/session-word {:ru "учёба" :de "Lernen" :en "learning"}
   :learn/session-status-open {:ru "идёт" :de "läuft" :en "in progress"}
   :learn/session-status-passed {:ru "сдано" :de "bestanden" :en "passed"}
   :learn/session-status-failed {:ru "не сдано" :de "nicht bestanden" :en "not passed"}
   :learn/diagnostic-t {:ru "Диагностика" :de "Diagnose" :en "Diagnostic"}
   :learn/diagnostic-lead {:ru "Без подсказок и без обратной связи — так видно, что вы уже знаете. Ошибка — не беда: это ровно то, что войдёт в ваш курс."
                           :de "Ohne Hinweise und ohne Rückmeldung — so zeigt sich, was Sie schon können. Ein Fehler ist kein Problem: genau das kommt in Ihren Kurs."
                           :en "No hints and no feedback — that is how we see what you already know. A miss is fine: it is exactly what goes into your course."}
   :learn/progress {:ru "{n} из {m}" :de "{n} von {m}" :en "{n} of {m}"}
   :learn/cloze-placeholder {:ru "Ваш ответ" :de "Ihre Antwort" :en "Your answer"}
   :learn/answer {:ru "Ответить" :de "Antworten" :en "Answer"}
   :learn/ex-run {:ru "Выполнить" :de "Ausführen" :en "Run"}
   :learn/ex-run-hint {:ru "Посмотреть, что выдаст ваш код (Ctrl+Enter). Это не ответ." :de "Ansehen, was Ihr Code ausgibt (Strg+Enter). Das ist keine Antwort." :en "See what your code produces (Ctrl+Enter). This is not an answer."}
   :learn/scratch-open {:ru "Песочница · {rt}" :de "Sandkasten · {rt}" :en "Scratchpad · {rt}"}
   :learn/scratch-t {:ru "Песочница · {rt}" :de "Sandkasten · {rt}" :en "Scratchpad · {rt}"}
   :learn/scratch-lead {:ru "пробуйте что угодно — это не проверка и никуда не записывается" :de "probieren Sie alles aus — das ist keine Prüfung und wird nirgends festgehalten" :en "try anything — it is not a check and nothing is recorded"}
   :learn/scratch-close {:ru "Закрыть песочницу" :de "Sandkasten schließen" :en "Close the scratchpad"}
   :learn/scratch-ask {:ru "Спросить ассистента, почему не работает"
                       :de "Den Assistenten fragen, warum es nicht geht"
                       :en "Ask the assistant why it fails"}
   :learn/scratch-ask-text {:ru "Почему этот код не работает?\n{code}\n\nРезультат:\n{out}" :de "Warum funktioniert dieser Code nicht?\n{code}\n\nErgebnis:\n{out}" :en "Why does this code fail?\n{code}\n\nResult:\n{out}"}
   :learn/mode-tutor {:ru "помогает учиться · в рамках курса"
                      :de "hilft beim Lernen · im Rahmen des Kurses"
                      :en "helps you learn · within the course"}
   :learn/tutor-looked {:ru "🔎 ассистент смотрит: {name} {args}"
                        :de "🔎 der Assistent sieht nach: {name} {args}"
                        :en "🔎 the assistant looks up: {name} {args}"}
   :learn/tutor-empty {:ru "Ассистент ничего не ответил — спросите ещё раз."
                       :de "Der Assistent hat nichts geantwortet — fragen Sie noch einmal."
                       :en "The assistant gave no answer — ask again."}
   :learn/tutor-tool-limit {:ru "Ассистент долго искал и не успел ответить — спросите иначе или короче."
                            :de "Der Assistent hat lange gesucht und nicht geantwortet — fragen Sie anders oder kürzer."
                            :en "The assistant kept looking and did not answer — ask differently or more briefly."}
   :learn/marks-toggle {:ru "Подсветка сути и примеров" :de "Kern und Beispiele hervorheben" :en "Highlight the essence and examples"}
   :learn/marks-essence {:ru "суть" :de "Kern" :en "essence"}
   :learn/marks-example {:ru "пример" :de "Beispiel" :en "example"}
   :ui/marks-hint {:ru "Необязательно: ==так== выделяется главное предложение, ++так++ — пример."
                   :de "Optional: ==so== hebt den zentralen Satz hervor, ++so++ ein Beispiel."
                   :en "Optional: ==like this== marks the key sentence, ++like this++ an example."}
   :learn/no-items-left {:ru "У темы «{title}» не осталось вопросов, которые можно задать честно, — она отмечена как непроверенная. Идём дальше." :de "Für „{title}“ ist keine Frage übrig, die sich ehrlich stellen lässt — das Thema gilt als ungeprüft. Weiter." :en "“{title}” has no question left that can be asked honestly — it is marked untested. Moving on."}
   :learn/ex-no-output {:ru "Код ничего не вывел." :de "Der Code hat nichts ausgegeben." :en "The code printed nothing."}
   :learn/ex-timeout {:ru "Код работал дольше 10 секунд и был остановлен — возможно, бесконечный цикл." :de "Der Code lief länger als 10 Sekunden und wurde gestoppt — vielleicht eine Endlosschleife." :en "The code ran longer than 10 seconds and was stopped — maybe an endless loop."}
   :learn/ex-empty {:ru "Запрос вернул пустой результат." :de "Die Abfrage lieferte ein leeres Ergebnis." :en "The query returned no rows."}
   :learn/ex-more {:ru "Показаны первые 20 из {n} строк." :de "Die ersten 20 von {n} Zeilen." :en "Showing the first 20 of {n} rows."}
   :learn/ex-no-tx {:ru "Управлять транзакцией здесь нельзя: каждый запуск идёт на чистых данных." :de "Transaktionssteuerung ist hier nicht erlaubt: jeder Lauf beginnt mit frischen Daten." :en "Transaction control is not allowed here: every run starts from fresh data."}
   :learn/ex-engine-failed {:ru "Среда выполнения в браузере не запустилась: " :de "Die Laufzeitumgebung im Browser ist nicht gestartet: " :en "The in-browser runtime did not start: "}
   :learn/plan-t {:ru "Ваш курс: {n} из {m} тем" :de "Ihr Kurs: {n} von {m} {m|Thema|Themen}" :en "Your course: {n} of {m} {m|topic|topics}"}
   :learn/plan-lead {:ru "Только пробелы, сначала то, без чего не обойтись."
                     :de "Nur die Lücken, das Vorausgesetzte zuerst."
                     :en "Only the gaps, what is needed first comes first."}
   :learn/untested-list {:ru "Пропущено, вопросов пока нет: {list}. Эти темы никто не проверял — и пройденными мы их не считаем."
                         :de "Übersprungen, es gibt noch keine Fragen: {list}. Diese Themen wurden nicht geprüft — und gelten nicht als gekonnt."
                         :en "Skipped, no questions yet: {list}. Nobody checked these, and we do not count them as known."}
   :learn/unexamined-one {:ru "Одну цель курса проверить нечем — по ней не осталось вопросов, которых вы ещё не видели."
                          :de "Ein Kursziel lässt sich nicht prüfen — dafür ist keine Frage übrig, die Sie noch nicht gesehen haben."
                          :en "One course target cannot be checked: no question you have not already seen is left for it."}
   :learn/unexamined-few {:ru "{n} цели курса проверить нечем — по ним не осталось вопросов, которых вы ещё не видели."
                          :de "{n} Kursziele lassen sich nicht prüfen — dafür ist keine Frage übrig, die Sie noch nicht gesehen haben."
                          :en "{n} course targets cannot be checked: no question you have not already seen is left for them."}
   :learn/unexamined-many {:ru "{n} целей курса проверить нечем — по ним не осталось вопросов, которых вы ещё не видели."
                           :de "{n} Kursziele lassen sich nicht prüfen — dafür ist keine Frage übrig, die Sie noch nicht gesehen haben."
                           :en "{n} course targets cannot be checked: no question you have not already seen is left for them."}
   :learn/unexamined-result {:ru "Не проверено целей: {n} — {list}. Для них не осталось вопросов, которых вы ещё не видели, поэтому курс не может считаться сданным."
                             :de "Nicht geprüfte Ziele: {n} — {list}. Für sie ist keine ungesehene Frage übrig, daher kann der Kurs nicht als bestanden gelten."
                             :en "Targets not examined: {n} — {list}. No question you had not already seen was left for them, so the course cannot count as passed."}
   :learn/self-checked {:ru "Самопроверка: курс собран из вашего материала, вопросы проверяли вы сами. Прогресс засчитывается только вам и не служит подтверждением."
                        :de "Selbstprüfung: Der Kurs entstand aus Ihrem Material, die Fragen haben Sie selbst geprüft. Der Fortschritt zählt nur für Sie und ist kein Nachweis."
                        :en "Self-checked: this course was built from your material and you reviewed its questions yourself. Progress counts for you only and certifies nothing."}
   :ui/cat-self-checked {:ru "самопроверка" :de "Selbstprüfung" :en "self-checked"}
   :learn/plan-lead-again {:ru "Новый раунд: только то, что не сошлось на проверке."
                           :de "Neue Runde: nur das, was in der Prüfung nicht saß."
                           :en "New round: only what did not hold in the final."}
   :learn/known-list {:ru "Уже знаете: {list}" :de "Sie können schon: {list}" :en "Already known: {list}"}
   :learn/inferred-list {:ru "Не спрашивали — вы ответили на тему сложнее, которая их требует: {list}. Считаем знакомыми, но не проверенными."
                         :de "Nicht gefragt — Sie haben ein schwierigeres Thema beantwortet, das sie voraussetzt: {list}. Wir nehmen sie als bekannt an, geprüft sind sie nicht."
                         :en "Not asked — you answered a harder topic that requires them: {list}. Assumed known, not checked."}
   :learn/start-learning {:ru "Учиться" :de "Lernen" :en "Learn"}
   :learn/learn-t {:ru "Тема {n} из {m}" :de "Thema {n} von {m}" :en "Topic {n} of {m}"}
   :learn/check-t {:ru "Проверка" :de "Prüfung" :en "Check"}
   :learn/check-me {:ru "Проверить себя" :de "Mich prüfen" :en "Check me"}
   :learn/why-fallback {:ru "Верный ответ: {a}." :de "Richtige Antwort: {a}." :en "The correct answer is {a}."}
   :learn/ex-solution-was {:ru "Эталонное решение:" :de "Musterlösung:" :en "Reference solution:"}
   :learn/tutor-during-check {:ru "На время проверки ассистент выключен — ответ должен быть ваш. Сразу после ответа он вернётся."
                              :de "Während der Prüfung ist der Assistent aus — die Antwort muss Ihre sein. Gleich danach ist er wieder da."
                              :en "The assistant is off while the question is live — the answer must be yours. It returns as soon as you answer."}
   :learn/check-lead {:ru "Готовы? Два верных ответа подряд закрывают тему." :de "Zwei richtige Antworten in Folge schließen das Thema." :en "Two correct in a row close the topic."}
   :learn/right {:ru "Верно" :de "Richtig" :en "Correct"}
   :learn/wrong {:ru "Неверно" :de "Falsch" :en "Wrong"}
   :learn/streak {:ru "подряд: {n}" :de "in Folge: {n}" :en "in a row: {n}"}
   :learn/next {:ru "Дальше" :de "Weiter" :en "Next"}
   :learn/final-t {:ru "Итоговая проверка" :de "Abschlussprüfung" :en "Final check"}
   :learn/final-lead {:ru "По одному вопросу на каждую цель курса, без подсказок. Порог — {n}%."
                      :de "Eine Frage pro Kursziel, ohne Hinweise. Schwelle: {n}%."
                      :en "One question per course target, no hints. Threshold: {n}%."}
   :learn/start-final {:ru "Начать проверку" :de "Prüfung starten" :en "Start the check"}
   :learn/assistant-locked {:ru "Ассистент выключен: это ваша работа. Он вернётся сразу после проверки."
                            :de "Der Assistent ist aus: das ist Ihre Arbeit. Gleich nach der Prüfung ist er wieder da."
                            :en "The assistant is off: this is your own work. It returns right after the check."}
   :learn/passed {:ru "Сдано" :de "Bestanden" :en "Passed"}
   :learn/failed {:ru "Пока не сдано" :de "Noch nicht bestanden" :en "Not passed yet"}
   :learn/score {:ru "{ok} из {n} верно — {pct}% при пороге {t}%" :de "{ok} von {n} richtig — {pct}% bei Schwelle {t}%" :en "{ok} of {n} correct — {pct}% against a {t}% threshold"}
   :learn/debrief-t {:ru "Разбор ошибок" :de "Fehleranalyse" :en "Debrief"}
   :learn/correct-was {:ru "Верный ответ: {a}" :de "Richtige Antwort: {a}" :en "Correct answer: {a}"}
   :learn/done {:ru "Все курсы" :de "Alle Kurse" :en "All courses"}
   :learn/recap {:ru "Теперь вы умеете: {list}." :de "Jetzt können Sie: {list}." :en "You can now: {list}."}
   :learn/tutor-t {:ru "Ассистент"
                   :de "Assistent"
                   :en "Assistant"}
   :learn/tutor-lead {:ru "Объяснит иначе, приведёт пример, ответит на вопрос по теме. Ответы на проверку не выдаёт."
                      :de "Erklärt anders, bringt ein Beispiel, beantwortet Fragen zum Thema. Die Prüfungsantworten verrät er nicht."
                      :en "Explains another way, gives an example, answers questions on the topic. It will not give away the check."}
   :learn/tutor-nokey {:ru "Ассистент работает с вашим ключом модели — задайте его в настройках:"
                       :de "Der Assistent arbeitet mit Ihrem Modellschlüssel — in den Einstellungen eintragen:"
                       :en "The assistant runs on your own model key — set it in settings:"}
   :learn/tutor-placeholder {:ru "Не понял(а)… объясни на примере" :de "Ich verstehe nicht … erkläre es an einem Beispiel" :en "I don't get it… explain with an example"}
   :learn/tutor-send {:ru "Спросить" :de "Fragen" :en "Ask"}
   :learn/tutor-thinking {:ru "…думаю…" :de "…denke nach…" :en "…thinking…"}
   :learn/tutor-error {:ru "Ошибка: " :de "Fehler: " :en "Error: "}
   :learn/next-round {:ru "Раунд {n}: закрыть пробелы" :de "Runde {n}: Lücken schließen" :en "Round {n}: close the gaps"}
   ;; the same words in a data graph (-data) and an ontology graph (-onto): i18n/tk picks them
   :ui/link-mode-hint-data {:ru "Режим связи: выберите первый узел, затем второй." :de "Verknüpfungsmodus: Wählen Sie den ersten Knoten, dann den zweiten." :en "Link mode: pick the first node, then the second."}
   :ui/link-mode-hint-onto {:ru "Режим связи: выберите первый тип, затем второй." :de "Verknüpfungsmodus: Wählen Sie den ersten Typ, dann den zweiten." :en "Link mode: pick the first type, then the second."}
   :ui/view-path-hint-data {:ru "Путь от «{title}»: нажмите второй узел или найдите его (Ctrl+K). Esc — отмена" :de "Pfad von „{title}“: tippen Sie den zweiten Knoten an oder suchen Sie ihn (Strg+K). Esc — abbrechen" :en "Path from «{title}»: tap the other node or find it (Ctrl+K). Esc — cancel"}
   :ui/view-path-hint-onto {:ru "Путь от «{title}»: нажмите второй тип или найдите его (Ctrl+K). Esc — отмена" :de "Pfad von „{title}“: tippen Sie den zweiten Typ an oder suchen Sie ihn (Strg+K). Esc — abbrechen" :en "Path from «{title}»: tap the other type or find it (Ctrl+K). Esc — cancel"}
   :ui/view-topics-data {:ru "на карте: {n}" :de "auf der Karte: {n}" :en "on the map: {n}"}
   :ui/hubs-hint-data {:ru "Узлы с наибольшим числом связей — нажмите, чтобы карта встала вокруг него" :de "Die Knoten mit den meisten Verknüpfungen — antippen, um die Karte darum aufzubauen" :en "The nodes with the most links — tap one to build the map around it"}
   :ui/hood-note-data {:ru "Показаны {n} из {m} узлов — рядом с «{title}». «+N» раскрывает скрытое; «Центр здесь» в меню узла — перейти к нему; Ctrl+K — найти любой" :de "{n} von {m} Knoten — rund um „{title}“. „+N“ klappt Verborgenes auf; „Hier zentrieren“ im Menü eines Knotens geht dorthin; Strg+K findet jeden" :en "Showing {n} of {m} nodes — around «{title}». «+N» opens what is hidden; «Centre here» in a node's menu moves there; Ctrl+K finds any"}
   :ui/galaxy-note-data {:ru "Галактика «{name}»: узлов {n}, показаны самые связанные. Нажмите звезду — откроется её звёздная система; круги по краю — соседние галактики, число на линии — связей с ними; подписаны самые связанные звёзды, остальные — при наведении" :de "Galaxie „{name}“: {n} Knoten, die am stärksten verbundenen gezeigt. Tippen Sie einen Stern an für sein Sternsystem; die Kreise am Rand sind die Nachbargalaxien, die Zahl auf der Linie die Verknüpfungen zu ihnen; beschriftet sind die am stärksten verbundenen Sterne, die übrigen beim Darüberfahren" :en "Galaxy «{name}»: {n} {n|node|nodes}, the most connected shown. Tap a star for its star system; the discs at the edge are the neighbouring galaxies, the number on the line the links to them; the most connected stars are named, the rest on hover"}
   :ui/galaxy-none-data {:ru "Этот узел не входит ни в одну галактику — у него слишком мало связей. Esc — назад" :de "Dieser Knoten gehört zu keiner Galaxie — er hat zu wenige Verknüpfungen. Esc — zurück" :en "This node is in no galaxy — it has too few links. Esc — back"}
   :ui/views-none-hint-data {:ru "Соберите вид из меню узла (правый щелчок) или попросите ассистента — и нажмите «Сохранить»." :de "Stellen Sie eine Ansicht über das Menü eines Knotens (Rechtsklick) zusammen oder bitten Sie den Assistenten — dann „Speichern“." :en "Make one from a node's menu (right-click) or ask the assistant — then press Save."}
   :ui/topic-not-found-data {:ru "Узел не найден." :de "Knoten nicht gefunden." :en "Node not found."}
   :ui/topic-not-found-onto {:ru "Тип не найден." :de "Typ nicht gefunden." :en "Type not found."}
   :ui/error-discarded-data {:ru "Этот узел уже был отклонён" :de "Dieser Knoten wurde bereits abgelehnt" :en "This node was already discarded"}
   :ui/error-missing-endpoint-data {:ru "Связь между несуществующими узлами — сначала примите оба" :de "Verknüpfung zwischen nicht existierenden Knoten — zuerst beide annehmen" :en "Link between nodes that don't exist — accept both first"}
   :ui/error-exists-data {:ru "«{detail}» уже есть — правки идут через новую версию" :de "„{detail}“ gibt es schon — Änderungen laufen über eine neue Version" :en "“{detail}” already exists — edits go through a new version"}
   :ui/topics-on-source-heading-data {:ru " Узлы на этом источнике" :de " Knoten zu dieser Quelle" :en " Nodes on this source"}
   :ui/layout-to-layers-data {:ru "Раскладка слоями: начала цепочек слева" :de "In Schichten: die Anfänge der Ketten links" :en "Layered layout: where chains start, on the left"}
   :tour/chat-data {:ru "Бросьте текст или PDF — ассистент предложит узлы и связи карточками. Ничего не попадает в граф без вашего принятия." :de "Text oder PDF hineingeben — der Assistent schlägt Knoten und Verknüpfungen als Karten vor. Nichts landet ohne Ihre Annahme im Graphen." :en "Drop text or a PDF — the assistant proposes nodes and links as cards. Nothing enters the graph without your accept."}
   :tour/chat-onto {:ru "Бросьте текст или PDF — ассистент предложит типы и связи карточками. Ничего не попадает в онтологию без вашего принятия." :de "Text oder PDF hineingeben — der Assistent schlägt Typen und Verknüpfungen als Karten vor. Nichts landet ohne Ihre Annahme in der Ontologie." :en "Drop text or a PDF — the assistant proposes types and links as cards. Nothing enters the ontology without your accept."}
   :tour/hubs-data {:ru "Внизу списка видов — «Самые связанные», центры большого графа. Щелчок — звёздная система вокруг узла. На карте щелчок только выделяет; «Центр здесь» в меню узла строит систему вокруг него. «+N» раскрывает скрытое рядом, «−» сворачивает обратно." :de "Unten in der Liste der Ansichten: „Am stärksten verbunden“, die Zentren eines großen Graphen. Ein Klick baut das Sternsystem um den Knoten. Auf der Karte wählt ein Klick nur aus; „Hier zentrieren“ im Menü eines Knotens baut das System darum. „+N“ klappt Verborgenes daneben auf, „−“ klappt es wieder zu." :en "At the bottom of the views list: «Most connected», the centres of a big graph. A click builds the star system round a node. On the map a click only selects; «Centre here» in a node's menu builds the system round it. «+N» opens what is hidden beside it, «−» folds it back."}
   :ctour/cards-data {:ru "Ассистент ничего не добавляет сам: каждый узел и каждая связь — карточка. На карте они видны пунктирными призраками." :de "Der Assistent fügt nichts selbst hinzu: jeder Knoten, jede Verknüpfung ist eine Karte. Auf der Karte erscheinen sie als gestrichelte Geister." :en "The assistant adds nothing itself: every node and link is a card. On the map they appear as dashed ghosts."}
   :ctour/cards-onto {:ru "Ассистент ничего не добавляет сам: каждый тип и каждая связь — карточка. На карте они видны пунктирными призраками." :de "Der Assistent fügt nichts selbst hinzu: jeder Typ, jede Verknüpfung ist eine Karte. Auf der Karte erscheinen sie als gestrichelte Geister." :en "The assistant adds nothing itself: every type and link is a card. On the map they appear as dashed ghosts."}
   ;; the add dialog's type: chosen, never preselected (novice walk 2026-12-05)
   :ui/pick-type {:ru "Выберите тип…" :de "Typ wählen…" :en "Choose a type…"}
   :ui/pick-type-first {:ru "Сначала выберите тип" :de "Zuerst einen Typ wählen" :en "Choose a type first"}
   :ui/add-fill {:ru "Заполните: {fields}." :de "Bitte ausfüllen: {fields}." :en "Fill in: {fields}."}
   :ui/add-fix {:ru "Исправьте: {fields}." :de "Bitte korrigieren: {fields}." :en "Correct: {fields}."}
   :ui/add-of-type {:ru "Добавить {type}" :de "{type} hinzufügen" :en "Add {type}"}
   ;; owned parts and references in a typed form (loretile.parts)
   :ui/link-owns {:ru "Состав: узел целевого типа создаётся вместе с исходным и принадлежит ему" :de "Komposition: der Knoten des Zieltyps entsteht mit dem Quellknoten und gehört ihm" :en "Composition: the node of the to type is created with the from node and belongs to it"}
   :ui/parts-add {:ru "+ Добавить: {type}" :de "+ {type} hinzufügen" :en "+ Add {type}"}
   :ui/parts-name-it {:ru "Дайте название" :de "Bitte benennen" :en "Give it a name"}
   :ui/parts-too-few {:ru "Нужно не меньше {min}, сейчас {have}" :de "Mindestens {min} nötig, jetzt {have}" :en "At least {min} needed, {have} now"}
   :ui/ref-search {:ru "Найти: {type}" :de "{type} suchen" :en "Find {type}"}
   :ui/ref-unpicked {:ru "«{q}» не выбрано из списка — выберите или сотрите" :de "„{q}“ ist nicht aus der Liste gewählt — wählen oder löschen" :en "“{q}” is not picked from the list — pick it or clear it"}
   :ui/ref-none {:ru "Ничего не найдено" :de "Nichts gefunden" :en "Nothing found"}
   :ui/ref-new {:ru "+ Создать: {type}" :de "+ Neu: {type}" :en "+ New {type}"}
   ;; a WIZARD (loretile.wizard-card): one typed form walked in pages
   :ui/wizard-step {:ru "Шаг {n} из {of} · {page}" :de "Schritt {n} von {of} · {page}" :en "Step {n} of {of} · {page}"}
   :ui/wizard-next {:ru "Далее" :de "Weiter" :en "Next"}
   :ui/wizard-back {:ru "Назад" :de "Zurück" :en "Back"}
   :ui/wizard-review {:ru "Проверка" :de "Überprüfen" :en "Review"}
   :ui/wizard-rest {:ru "Остальное" :de "Weiteres" :en "Everything else"}
   :ui/wizard-edit-page {:ru "Изменить" :de "Ändern" :en "Edit"}
   :ui/wizard-nothing {:ru "Ничего не заполнено" :de "Nichts ausgefüllt" :en "Nothing filled in"}
   :ui/wizard-skipped {:ru "Не спрашивалось: {pages} — заполненное там не сохранится." :de "Nicht gefragt: {pages} — was dort ausgefüllt war, wird nicht gespeichert." :en "Not asked: {pages} — what was filled in there is left out."}
   :ui/wizard-fix {:ru "Исправьте отмеченное на этой странице." :de "Bitte das Markierte auf dieser Seite korrigieren." :en "Correct what is marked on this page."}
   :ui/wizard-draft {:ru "Есть черновик от {when}." :de "Es gibt einen Entwurf vom {when}." :en "There is a draft from {when}."}
   :ui/wizard-unkept {:ru "Личные данные в черновике не хранятся — введите заново: {fields}." :de "Persönliche Angaben bleiben nicht im Entwurf — bitte neu eingeben: {fields}." :en "Personal data is not kept in a draft — enter it again: {fields}."}
   :ui/wizard-resume {:ru "Продолжить черновик" :de "Entwurf fortsetzen" :en "Resume draft"}
   :ui/wizard-discard {:ru "Удалить черновик" :de "Entwurf verwerfen" :en "Discard"}
   :ui/wizard-edit {:ru "Изменить по шагам" :de "Schrittweise bearbeiten" :en "Edit as wizard"}
   :ui/wizard-name {:ru "Название" :de "Name" :en "Name"}
   :ui/wizard-definition {:ru "Описание" :de "Beschreibung" :en "Description"}
   :ui/wizard-unjudged {:ru "Не удалось проверить, какие шаги нужны, — показаны все." :de "Welche Schritte nötig sind, ließ sich nicht prüfen — alle werden gezeigt." :en "Could not check which steps apply — all are shown."}
   :ui/wizard-flat {:ru "Всё на одной странице" :de "Alles auf einer Seite" :en "All on one page"}
   :ui/view-open-system {:ru "Открыть звёздную систему" :de "Sein Sternsystem öffnen" :en "Open its star system"}
   :ui/fit {:ru "Показать всё (0)" :de "Alles zeigen (0)" :en "Fit everything (0)"}
   :ui/legend-onto-type {:ru "тип — у каждого свой цвет" :de "Typ — jeder in seiner Farbe" :en "type — each its own colour"}
   :ui/legend-onto-interface {:ru "интерфейс — пунктирное кольцо" :de "Schnittstelle — gestrichelter Ring" :en "interface — a dashed ring"}
   :ui/legend-onto-value-type {:ru "формат значения — контур" :de "Werteformat — nur Umriss" :en "value format — an outline"}
   :ui/material-change {:ru "Смысл изменился — зависимые темы на проверку"
                        :de "Bedeutung geändert — abhängige Themen zur Prüfung"
                        :en "Meaning changed — flag dependent topics for review"}

   ;; edge-type chooser
   :ui/link-added {:ru "Связь добавлена" :de "Verknüpfung hinzugefügt" :en "Link added"}

   ;; add-object-form
   :ui/learning-object {:ru "материал"
                        :de "Material"
                        :en "material"}
   :ui/audience-placeholder {:ru "Для кого (роли через запятую; пусто = для всех)"
                              :de "Für wen (Rollen durch Komma getrennt; leer = für alle)"
                              :en "For whom (roles comma-separated; empty = for everyone)"}
   :ui/no-source {:ru "без источника" :de "ohne Quelle" :en "no source"}
   :ui/anchor-placeholder {:ru "p12 / раздел" :de "S. 12 / Abschnitt" :en "p12 / section"}
   :ui/object-text-placeholder {:ru "Текст материала…"
                                :de "Text des Materials…"
                                :en "Material text…"}
   :ui/lo-added {:ru "Материал добавлен"
                 :de "Material hinzugefügt"
                 :en "Material added"}
   :ui/add-lo {:ru "Добавить материал"
               :de "Material hinzufügen"
               :en "Add material"}

   ;; add-item-form
   :ui/question {:ru "вопрос" :de "Frage" :en "question"}
   :ui/single-choice-option {:ru "один вариант" :de "eine Auswahl" :en "single choice"}
   :ui/cloze-option {:ru "пропуск в тексте"
                     :de "Lücke im Text"
                     :en "a gap in the text"}
   :ui/cloze-text-placeholder {:ru "Текст с ___ пропуском" :de "Text mit ___ Lücke" :en "Text with ___ gap"}
   :ui/question-placeholder {:ru "Вопрос" :de "Frage" :en "Question"}
   :ui/option-placeholder {:ru "Вариант ответа" :de "Antwortoption" :en "Answer option"}
   :ui/option-right {:ru "Верный ответ" :de "Richtige Antwort" :en "The right answer"}
   :ui/option-add {:ru "вариант" :de "Option" :en "option"}
   :ui/option-hint {:ru "Нужно минимум два разных варианта; отметьте верный." :de "Mindestens zwei verschiedene Optionen; markieren Sie die richtige." :en "At least two different options; mark the right one."}
   :ui/answer-placeholder {:ru "Ответ" :de "Antwort" :en "Answer"}
   :ui/question-added {:ru "Вопрос добавлен" :de "Frage hinzugefügt" :en "Question added"}
   :ui/add-question {:ru "Добавить вопрос" :de "Frage hinzufügen" :en "Add question"}

   ;; concept panel
   :ui/topic-not-found {:ru "Тема не найдена." :de "Thema nicht gefunden." :en "Topic not found."}
   :ui/back-to-map {:ru "← карта" :de "← Karte" :en "← map"}
   :ui/status-ready {:ru "готова к публикации" :de "veröffentlichbar" :en "ready to publish"}
   :ui/status-accepted {:ru "принята" :de "angenommen" :en "accepted"}
   :ui/status-stale {:ru "устарела" :de "veraltet" :en "stale"}
   :ui/status-deprecated {:ru "выведена" :de "ausgemustert" :en "deprecated"}
   :ui/status-draft {:ru "черновик" :de "Entwurf" :en "draft"}
   :ui/opens-arrow {:ru "открывает → {title}" :de "eröffnet → {title}" :en "unlocks → {title}"}
   :ui/lo-heading {:ru " Материал ({n})"
                   :de " Material ({n})"
                   :en " Material ({n})"}
   :ui/audience-prefix {:ru " · для: " :de " · für: " :en " · for: "}
   :ui/origin-drafted {:ru " · черновик ИИ, принят куратором"
                        :de " · KI-Entwurf, vom Kurator angenommen"
                        :en " · AI draft, accepted by the curator"}
   :ui/origin-generated {:ru " · сгенерировано, не проверено" :de " · generiert, nicht geprüft" :en " · generated, unverified"}
   :ui/source-word {:ru "источник" :de "Quelle" :en "source"}
   :ui/sources-heading {:ru " Источники" :de " Quellen" :en " Sources"}
   :ui/questions-heading {:ru " Вопросы ({n})" :de " Fragen ({n})" :en " Questions ({n})"}

   ;; source panel
   :ui/version-word {:ru "версия" :de "Version" :en "version"}
   :ui/chars-suffix {:ru " знаков" :de " Zeichen" :en " characters"}
   :ui/download-original {:ru "скачать оригинал" :de "Original herunterladen" :en "download original"}
   :ui/topics-on-source-heading {:ru " Темы на этом источнике" :de " Themen zu dieser Quelle" :en " Topics on this source"}
   :ui/chips-more {:ru "…и ещё {n}" :de "…und {n} weitere" :en "…and {n} more"}
   :ui/lo-heading-plain {:ru " Материал"
                         :de " Material"
                         :en " Material"}
   :ui/text-heading {:ru " Текст" :de " Text" :en " Text"}
   :ui/loading-text {:ru "…читаю…" :de "…lese…" :en "…reading…"}
   :ui/no-extracted-text {:ru "Извлечённый текст не сохранён (документ приложен в другом браузере?)."
                           :de "Kein extrahierter Text gespeichert (Dokument in einem anderen Browser angehängt?)."
                           :en "No extracted text saved (was the document attached in another browser?)."}
   :ui/source-not-found {:ru "Источник не найден." :de "Quelle nicht gefunden." :en "Source not found."}

   ;; course forms
   :ui/ready {:ru "готова" :de "bereit" :en "ready"}
   :ui/not-ready {:ru "не готова" :de "nicht bereit" :en "not ready"}
   :ui/new-course {:ru "Новый курс" :de "Neuer Kurs" :en "New course"}
   :ui/course-name-placeholder {:ru "Название курса" :de "Kursname" :en "Course name"}
   :ui/pass-threshold-label {:ru "Порог сдачи, %" :de "Bestehensschwelle, %" :en "Pass threshold, %"}
   :ui/language-label {:ru "Язык" :de "Sprache" :en "Language"}
   :ui/course-goals-heading {:ru " Цели курса — тема и уровень" :de " Kursziele — Thema und Niveau" :en " Course goals — topic and level"}
   :ui/add-topics-first {:ru "Сначала добавьте темы." :de "Fügen Sie zuerst Themen hinzu." :en "Add topics first."}
   :ui/course-summary {:ru "{targets}, готовы: {m}"
                       :de "{targets}, bereit: {m}"
                       :en "{targets}, ready: {m}"}
   :ui/course-summary-prereqs {:ru " · план захватит ещё нужные заранее темы ({n}), готовы: {m}"
                               :de " · der Plan erfasst zusätzlich vorausgesetzte Themen ({n}), bereit: {m}"
                               :en " · the plan also pulls in topics needed first ({n}), ready: {m}"}
   :ui/course-published {:ru "Курс «{title}» опубликован" :de "Kurs „{title}“ veröffentlicht" :en "Course “{title}” published"}
   :ui/publish-blocked {:ru "Нельзя издать: каждой цели нужны 1 материал и 3 вопроса её уровня. {list}"
                        :de "Nicht veröffentlichbar: jedes Ziel braucht 1 Material und 3 Fragen auf seinem Niveau. {list}"
                        :en "Cannot publish: every target needs 1 material and 3 questions at its level. {list}"}
   :ui/publish-blocked-stale {:ru "Нельзя издать: материал этих целей изменился и ещё не просмотрен — {list}."
                              :de "Nicht veröffentlichbar: das Material dieser Ziele hat sich geändert und ist noch nicht durchgesehen — {list}."
                              :en "Cannot publish: the material of these targets changed and has not been reviewed yet — {list}."}
   :ui/republish-blocked {:ru "Нельзя издать обновление: не все цели готовы. Прежняя версия остаётся у учащихся."
                          :de "Update nicht veröffentlichbar: nicht alle Ziele sind bereit. Lernende behalten die bisherige Fassung."
                          :en "Cannot publish an update: not every target is ready. Learners keep the previous version."}
   :ui/publish-course {:ru "Опубликовать курс" :de "Kurs veröffentlichen" :en "Publish course"}
   :ui/course-ready-count {:ru "{n} / {m} готовы" :de "{n} / {m} bereit" :en "{n} / {m} ready"}
   :ui/any {:ru "любой" :de "beliebig" :en "any"}
   :ui/course-meta {:ru "порог сдачи {n}% · язык {lang}" :de "Bestehensschwelle {n}% · Sprache {lang}" :en "pass threshold {n}% · language {lang}"}
   :ui/goals-heading {:ru " Цели" :de " Ziele" :en " Goals"}
   :ui/prereqs-heading {:ru " Нужные заранее темы вне курса ({n})"
                        :de " Vorausgesetzte Themen außerhalb des Kurses ({n})"
                        :en " Topics needed first, outside the course ({n})"}
   :ui/prereqs-note {:ru "Попадут в план учащегося, но не в экзамен. Уровень — как у зависимой темы, если связь не задаёт свой."
                      :de "Landen im Lernplan, aber nicht in der Prüfung. Das Niveau folgt dem der abhängigen Thema, sofern die Verknüpfung kein eigenes vorgibt."
                      :en "These land in the learner's plan but not in the exam. The level follows the dependent topic's unless the link sets its own."}
   :ui/course-not-found {:ru "Курс не найден." :de "Kurs nicht gefunden." :en "Course not found."}

   ;; command palette
   :ui/map {:ru "Карта" :de "Karte" :en "Map"}
   :ui/assistant-intake {:ru "Ассистент" :de "Assistent" :en "Assistant"}
   :ui/new-topic {:ru "Новая тема" :de "Neues Thema" :en "New topic"}
   :ui/new-link {:ru "Новая связь" :de "Neue Verknüpfung" :en "New link"}
   :ui/save-sources-to-folder {:ru "Сохранить источники в папку…" :de "Quellen in einen Ordner speichern…" :en "Save sources to a folder…"}
   :ui/files-saved {:ru "Сохранено файлов: {n}" :de "Gespeicherte Dateien: {n}" :en "Files saved: {n}"}
   :ui/course-word {:ru "курс" :de "Kurs" :en "course"}
   :ui/topic-lower {:ru "тема" :de "Thema" :en "topic"}
   :ui/type-lower {:ru "тип" :de "Typ" :en "type"}
   :ui/node-lower {:ru "узел" :de "Knoten" :en "node"}
   :ui/field-named {:ru "Поле: {name}" :de "Feld: {name}" :en "Field: {name}"}
   :ui/palette-in-material {:ru "в материале темы" :de "im Material eines Themas" :en "in a topic's material"}
   :ui/palette-title-data {:ru "Найти узел или команду — ↑↓, Enter" :de "Knoten oder Befehl finden — ↑↓, Enter" :en "Find a node or command — ↑↓, Enter"}
   :ui/palette-title-onto {:ru "Найти тип, связь или команду — ↑↓, Enter" :de "Typ, Beziehung oder Befehl finden — ↑↓, Enter" :en "Find a type, relation or command — ↑↓, Enter"}
   :ui/palette-title {:ru "Найти тему, курс или команду — ↑↓, Enter" :de "Thema, Kurs oder Befehl finden — ↑↓, Enter" :en "Find a topic, course or command — ↑↓, Enter"}
   :ui/palette-placeholder {:ru "например: название темы или «настройки»" :de "z. B. ein Thema oder «Einstellungen»" :en "e.g. a topic name or “settings”"}
   :ui/palette-placeholder-node {:ru "например: название узла или «настройки»" :de "z. B. ein Knoten oder «Einstellungen»" :en "e.g. a node name or “settings”"}
   :ui/palette-placeholder-type {:ru "например: название типа или «настройки»" :de "z. B. ein Typ oder «Einstellungen»" :en "e.g. a type name or “settings”"}
   :ui/nothing-found {:ru "Ничего не найдено" :de "Nichts gefunden" :en "Nothing found"}
   :ui/palette-back {:ru "Назад" :de "Zurück" :en "Back"}
   :ui/palette-filter {:ru "Фильтр…" :de "Filtern…" :en "Filter…"}
   :ui/palette-loading {:ru "Загрузка…" :de "Wird geladen…" :en "Loading…"}
   :ui/palette-model {:ru "Выбрать ИИ-модель" :de "KI-Modell wählen" :en "Choose AI model"}
   :ui/palette-sessions {:ru "Сессии ассистента" :de "Sitzungen des Assistenten" :en "Assistant sessions"}
   ;; a server run's state (chat/run-card, the sessions view)
   :ui/run-state-queued {:ru "в очереди" :de "in der Warteschlange" :en "queued"}
   :ui/run-state-running {:ru "читаю" :de "liest" :en "reading"}
   :ui/run-state-waiting {:ru "ждёт" :de "wartet" :en "waiting"}
   :ui/run-state-done {:ru "готово" :de "fertig" :en "done"}
   :ui/run-state-failed {:ru "ошибка" :de "Fehler" :en "failed"}
   :ui/run-state-stopped {:ru "остановлено" :de "gestoppt" :en "stopped"}
   :ui/run-state-gone {:ru "сессии больше нет" :de "Sitzung nicht mehr vorhanden" :en "the session is gone"}
   ;; a trajectory row's outcome and kind (loretile.trajectory)
   :ui/traj-outcome-ok {:ru "готово" :de "fertig" :en "done"}
   :ui/traj-outcome-retried {:ru "готово после повторов" :de "fertig nach Wiederholungen" :en "done after retries"}
   :ui/traj-outcome-failed {:ru "не удалось" :de "fehlgeschlagen" :en "failed"}
   :ui/traj-outcome-running {:ru "идёт" :de "läuft" :en "running"}
   :ui/traj-outcome-waiting {:ru "ждёт повтора" :de "wartet auf Wiederholung" :en "waiting to try again"}
   :ui/traj-outcome-skipped {:ru "пропущено" :de "übersprungen" :en "skipped"}
   :ui/traj-outcome-pending {:ru "впереди" :de "steht aus" :en "pending"}
   :ui/traj-outcome-offered {:ru "предложено" :de "angeboten" :en "offered"}
   :ui/traj-outcome-dropped {:ru "не используется" :de "nicht verwendet" :en "not used"}
   :ui/traj-outcome-stale {:ru "может быть устаревшим" :de "möglicherweise veraltet" :en "may be out of date"}
   :ui/traj-kind-memory {:ru "Память" :de "Gedächtnis" :en "Memory"}
   :ui/traj-kind-memory-item {:ru "Запись памяти" :de "Gedächtniseintrag" :en "Memory item"}
   :ui/traj-kind-setup {:ru "Подготовка" :de "Vorbereitung" :en "Setup"}
   :ui/traj-kind-part {:ru "Часть документа" :de "Teil eines Dokuments" :en "A document's part"}
   :ui/traj-kind-merge {:ru "Слияние одинаковых" :de "Gleiches zusammenführen" :en "Merging the same"}
   :ui/traj-kind-links {:ru "Связи между найденным" :de "Verknüpfungen des Gefundenen" :en "Links between what was found"}
   :ui/traj-kind-settle {:ru "Сверка с графом" :de "Abgleich mit dem Graphen" :en "Checked against the graph"}
   :ui/traj-kind-model {:ru "Вызов ИИ-модели" :de "KI-Modell-Aufruf" :en "AI model call"}
   :ui/traj-kind-tool {:ru "Вызов инструмента" :de "Werkzeugaufruf" :en "Tool call"}
   :ui/palette-model-auto {:ru "Автоматически (по задаче)" :de "Automatisch (je Aufgabe)" :en "Automatic (per task)"}
   :ui/palette-graph {:ru "Открыть граф" :de "Graph öffnen" :en "Open graph"}
   :ui/palette-view {:ru "Открыть вид" :de "Ansicht öffnen" :en "Open view"}
   :ui/lang-ru {:ru "Русский" :de "Russisch" :en "Russian"}
   :ui/lang-de {:ru "Немецкий" :de "Deutsch" :en "German"}
   :ui/lang-en {:ru "Английский" :de "Englisch" :en "English"}
   :ui/model-this-conversation {:ru "Этот разговор: {model}" :de "Dieses Gespräch: {model}" :en "This conversation: {model}"}

   ;; shell
   :ui/tracker {:ru "{n} / {m} готовы к публикации" :de "{n} / {m} veröffentlichbar" :en "{n} / {m} ready to publish"}
   ;; the relation is in {detail} — a custom ontology's ordering relation is not `requires`
   :ui/error-cycle {:ru "Связь замкнула бы цикл: {detail} — отклонена"
                     :de "Die Verknüpfung würde einen Zyklus schließen: {detail} — abgelehnt"
                     :en "This link would close a loop: {detail} — rejected"}
   :ui/error-discarded {:ru "Эта тема уже была отклонена куратором"
                         :de "Dieses Thema wurde bereits vom Kurator abgelehnt"
                         :en "This topic was already discarded by the curator"}
   :ui/error-missing-endpoint {:ru "Связь между несуществующими темами — сначала примите обе"
                                :de "Verknüpfung zwischen nicht existierenden Themen — zuerst beide annehmen"
                                :en "Link between topics that don't exist — accept both first"}
   :ui/error-exists {:ru "Тема «{detail}» уже есть — правки идут через новую версию"
                      :de "Thema „{detail}“ gibt es schon — Änderungen laufen über eine neue Version"
                      :en "Topic “{detail}” already exists — edits go through a new version"}
   :ui/error-in-course {:ru "Эту тему изучают в курсе — сначала уберите её из целей курса"
                        :de "Dieses Thema ist Ziel eines Kurses — erst aus den Kurszielen entfernen"
                        :en "A course teaches this topic — remove it from the course targets first"}
   :ui/error-bad-import {:ru "Файл не импортирован: событие в нём не прошло проверку — граф не изменился. {detail}" :de "Datei nicht importiert: ein Ereignis darin hat die Prüfung nicht bestanden — der Graph ist unverändert. {detail}" :en "File not imported: an event in it failed the check — the graph is unchanged. {detail}"}
   :ui/error-included-read-only {:ru "Не сохранено: {detail} — из подключённой онтологии; её объявления здесь только читаются." :de "Nicht gespeichert: {detail} stammt aus einer eingebundenen Ontologie — ihre Deklarationen sind hier nur lesbar." :en "Not saved: {detail} comes from an included ontology — its declarations are read-only here."}
   ;; records, writers, personal values (wiki/Flow.md § 14: E8, E14)
   :ui/error-record-read-only {:ru "Не сохранено: {node} — запись, её пишет только подключённая система, человек её не меняет и не отмечает просмотренной." :de "Nicht gespeichert: {node} ist ein Protokolleintrag — nur das angebundene System schreibt ihn; ein Mensch ändert ihn nicht und markiert ihn nicht als geprüft." :en "Not saved: {node} is a record — only the connected system writes it; a person neither changes it nor marks it reviewed."}
   :ui/error-record-immutable {:ru "Не сохранено: запись {node} уже написана — она только дополняется новыми полями, а написанное не меняется." :de "Nicht gespeichert: der Eintrag {node} ist geschrieben — er bekommt nur neue Felder, Geschriebenes ändert sich nicht." :en "Not saved: the record {node} is written — it only gains new fields; what it holds never changes."}
   :ui/error-field-written-by {:ru "Не сохранено: поле «{field}» узла {node} пишет только система «{client}»." :de "Nicht gespeichert: das Feld „{field}“ von {node} schreibt nur das System „{client}“." :en "Not saved: the field “{field}” of {node} is written only by the system “{client}”."}
   :ui/error-personal-not-vaulted {:ru "Не сохранено: поле «{field}» узла {node} — персональные данные; они хранятся в хранилище сервера, а в журнал графа попадает только ссылка." :de "Nicht gespeichert: das Feld „{field}“ von {node} sind personenbezogene Daten — sie liegen im Tresor des Servers, ins Protokoll des Graphen kommt nur ein Verweis." :en "Not saved: the field “{field}” of {node} is personal data — it is kept in the server's vault, and only a reference goes into the graph's log."}
   :ui/error-vault-ref-foreign {:ru "Не сохранено: поле «{field}» узла {node} — персональные данные. Они остаются в своём графе и в файл не попадают, поэтому граф с ними из файла не загрузить — его можно дублировать." :de "Nicht gespeichert: das Feld „{field}“ von {node} sind personenbezogene Daten. Sie bleiben in ihrem Graphen und kommen nicht in die Datei — ein Graph damit lässt sich nicht aus einer Datei laden, aber duplizieren." :en "Not saved: the field “{field}” of {node} is personal data. It stays in its own graph and is not in the file, so a graph that holds it cannot be loaded from a file — duplicate it instead."}
   :ui/error-vault-unavailable {:ru "Не сохранено: поле «{field}» узла {node} — персональные данные, а у сервера нет ключа хранилища (VAULT_KEY). Попросите администратора его задать." :de "Nicht gespeichert: das Feld „{field}“ von {node} sind personenbezogene Daten, und der Server hat keinen Tresorschlüssel (VAULT_KEY). Bitten Sie den Administrator, ihn zu setzen." :en "Not saved: the field “{field}” of {node} is personal data, and the server has no vault key (VAULT_KEY). Ask its administrator to set one."}
   :ui/record-note {:ru "Запись: её написала система «{who}» — так было, а не проверенный людьми факт; здесь она только читается." :de "Protokolleintrag: das System „{who}“ hat ihn geschrieben — was geschah, keine von Menschen geprüfte Tatsache; hier nur lesbar." :en "A record: the system “{who}” wrote it — what happened, not a fact people curated; read-only here."}
   :ui/field-personal {:ru "личное" :de "persönlich" :en "personal"}
   :ui/field-personal-about {:ru "Персональные данные: значение хранится в хранилище сервера, в журнале графа — только ссылка на него." :de "Personenbezogene Daten: der Wert liegt im Tresor des Servers, im Protokoll des Graphen nur ein Verweis darauf." :en "Personal data: the value is kept in the server's vault; the graph's log holds only a reference to it."}
   :ui/field-erased {:ru "значение удалено из хранилища" :de "Wert aus dem Tresor gelöscht" :en "value erased from the vault"}
   ;; an add-on's problems shown as gaps (E13)
   :ui/addon-from {:ru "по словам «{addon}»" :de "laut „{addon}“" :en "says “{addon}”"}
   :ui/addon-problems-head {:ru "Замечания подключённых систем ({n})" :de "Hinweise angebundener Systeme ({n})" :en "Notes from connected systems ({n})"}
   ;; an add-on's actions on a node (wiki/Flow.md § 14, E2); {label} is the action's own, from the server's settings
   :ui/action-busy {:ru "{label}: отправляется…" :de "{label}: wird gesendet…" :en "{label}: sending…"}
   :ui/action-done {:ru "{label}: готово." :de "{label}: erledigt." :en "{label}: done."}
   :ui/action-open {:ru "Открыть" :de "Öffnen" :en "Open"}
   :ui/action-failed {:ru "{label}: не получилось — {why}" :de "{label}: hat nicht geklappt — {why}" :en "{label}: it did not work — {why}"}
   :ui/action-unreachable {:ru "подключённая система не отвечает" :de "das angebundene System antwortet nicht" :en "the connected system does not answer"}
   ;; an action's form as a dialog (a sheet on a narrow screen): «Start “Loan approval”»
   :ui/action-dialog-title {:ru "{label} «{name}»" :de "{label} „{name}“" :en "{label} “{name}”"}
   :ui/action-sending {:ru "{label}…" :de "{label}…" :en "{label}…"}
   :ui/action-missing {:ru "Не заполнено обязательных полей: {n}" :de "Leere Pflichtfelder: {n}" :en "Required fields left empty: {n}"}
   :ui/proc-start-case {:ru "Начать дело" :de "Vorgang starten" :en "Start case"}
   :ui/proc-starting {:ru "Запускается…" :de "Wird gestartet…" :en "Starting…"}
   :ui/proc-case-started {:ru "Дело начато: {title}" :de "Vorgang gestartet: {title}" :en "Case started: {title}"}
   :ui/proc-case-started-bare {:ru "Дело начато" :de "Vorgang gestartet" :en "Case started"}
   ;; a file field (a value type that declares `upload`): the file goes to the add-on's edge
   :ui/upload-busy {:ru "Загружается…" :de "Wird hochgeladen…" :en "Uploading…"}
   :ui/upload-too-large {:ru "файл слишком большой" :de "die Datei ist zu groß" :en "the file is too large"}
   :ui/upload-bad-type {:ru "файлы такого типа не принимаются" :de "Dateien dieser Art werden nicht angenommen" :en "files of this type are not accepted"}
   :ui/upload-failed {:ru "файл не загружен — {why}" :de "die Datei wurde nicht hochgeladen — {why}" :en "the file was not uploaded — {why}"}
   :ui/error-own-name-slash {:ru "Имя «{detail}» содержит «/» — так называются объявления подключённых онтологий (префикс/имя). Назовите без «/»." :de "Der Name „{detail}“ enthält „/“ — so heißen Deklarationen eingebundener Ontologien (Präfix/Name). Wählen Sie einen Namen ohne „/“." :en "The name “{detail}” holds a “/” — that is how an included ontology's declarations are named (prefix/name). Name it without “/”."}
   :ui/error-unreadable-id {:ru "«{id}» не может быть идентификатором связи или типа: в нём не бывает пробелов, запятых, кавычек и скобок. Можно буквы, цифры, «.», «_» и «-»." :de "„{id}“ kann keine Kennung einer Relation oder eines Typs sein: Leerzeichen, Kommas, Anführungszeichen und Klammern sind darin nicht erlaubt. Erlaubt sind Buchstaben, Ziffern, „.“, „_“ und „-“." :en "“{id}” cannot be the id of a relation or type: it has no spaces, commas, quotes or brackets. Letters, digits, “.”, “_” and “-” are fine."}
   :ui/import-forked {:ru "Онтология импортирована как самостоятельная: подключённые объявления стали её собственными и больше не обновляются." :de "Ontologie als eigenständige importiert: die eingebundenen Deklarationen sind jetzt ihre eigenen und werden nicht mehr aktualisiert." :en "Ontology imported on its own: its included declarations are now its own and are no longer updated."}
   :ui/error-bad-edn {:ru "Файл не прочитан: это не граф, сохранённый из Loretile (.edn), и не онтология в формате Turtle (.ttl). Ничего не изменилось." :de "Datei nicht gelesen: Das ist weder ein aus Loretile gespeicherter Graph (.edn) noch eine Ontologie im Format Turtle (.ttl). Nichts wurde geändert." :en "File not read: it is not a graph saved from Loretile (.edn), nor an ontology in the Turtle format (.ttl). Nothing changed."}
   :ui/graph-gone-elsewhere {:ru "Граф «{title}» удалён в другой вкладке" :de "Der Graph „{title}“ wurde in einem anderen Tab gelöscht" :en "The graph “{title}” was deleted in another tab"}
   :ui/error-bad-object-link {:ru "Связать можно только два разных материала одной темы." :de "Verknüpfen lassen sich nur zwei verschiedene Materialien desselben Themas." :en "Only two different materials of the same topic can be linked."}
   :ui/rel-id {:ru "Идентификатор связи (его читают экспорт и программы, которые читают граф)" :de "Kennung der Verknüpfung (Exporte und Programme, die den Graphen lesen, lesen sie)" :en "The link's id (exports and programs that read the graph read it)"}
   :ui/error-relation-exists {:ru "Связь «{id}» уже есть — выберите другой идентификатор" :de "Die Beziehung „{id}“ gibt es schon — wählen Sie eine andere Kennung" :en "A relation «{id}» already exists — choose another id"}
   :ui/cat-open-result {:ru "Открыть результат" :de "Ergebnis öffnen" :en "Open the result"}
   :ui/cat-take-again {:ru "Пройти заново" :de "Neu beginnen" :en "Take it again"}
   :ui/cat-ask-guide {:ru "Спросить ассистента"
                      :de "Den Assistenten fragen"
                      :en "Ask the assistant"}
   :ui/palette-to-author {:ru "Карта графа (автор)" :de "Graphkarte (Autor)" :en "Graph map (author)"}
   :ui/error-unknown-route {:ru "Нет такой страницы: {route} — открыта карта." :de "Diese Seite gibt es nicht: {route} — die Karte ist geöffnet." :en "No such page: {route} — the map is open."}
   :ui/error-server-refused {:ru "Правка не сохранена: {why}" :de "Änderung nicht gespeichert: {why}" :en "Edit not saved: {why}"}
   :ui/error-signed-out {:ru "Ваш вход закончился." :de "Ihre Anmeldung ist abgelaufen." :en "Your sign-in has ended."}
   :ui/error-another-person {:ru "Сейчас вошёл другой человек: на этой странице больше ничего не загружается и не сохраняется." :de "Jetzt ist jemand anderes angemeldet: Auf dieser Seite wird nichts mehr geladen und nichts gespeichert." :en "Someone else is signed in now: nothing on this page loads or saves any more."}
   :ui/load-anew {:ru "Загрузить страницу заново" :de "Seite neu laden" :en "Load the page anew"}
   :ui/sign-in-again {:ru "Войти снова" :de "Erneut anmelden" :en "Sign in again"}
   :ui/error-another-site {:ru "Сервер не признал эту страницу своей и отклонил её запрос: прокси по пути убирает заголовок X-Loretile — сообщите администратору." :de "Der Server hat diese Seite nicht als seine erkannt und ihre Anfrage abgelehnt: Ein Proxy auf dem Weg entfernt die Kopfzeile X-Loretile — bitte der Administration melden." :en "The server did not recognise this page as its own and refused its request: a proxy on the way removes the header X-Loretile — please tell your administrator."}
   :ui/error-server-unreachable {:ru "Нет связи — изменения сейчас не сохранятся." :de "Keine Verbindung — Änderungen werden gerade nicht gespeichert." :en "No connection — changes will not be saved right now."}
   :ui/error-unreachable-long {:ru "Сайт не отвечает больше минуты: он выключен или нет интернета. Изменения сейчас не сохранятся." :de "Die Seite antwortet seit über einer Minute nicht: Sie ist ausgeschaltet oder das Internet fehlt. Änderungen werden gerade nicht gespeichert." :en "The site has not answered for over a minute: it is switched off, or there is no internet. Changes will not be saved right now."}
   :ui/start-again {:ru "Запустить снова" :de "Wieder starten" :en "Start it again"}
   :ui/retrying {:ru "Пробую…" :de "Versuche es…" :en "Trying…"}
   :ui/retry-failed {:ru "В {time} снова нет ответа." :de "Um {time} wieder keine Antwort." :en "Tried again at {time}: no answer."}
   :ui/unsaved-personal {:ru "Личные данные, которые вы ввели, после перезагрузки страницы придётся ввести снова." :de "Eingegebene persönliche Daten müssen Sie nach dem Neuladen der Seite erneut eingeben." :en "Personal data you typed has to be typed again after the page reloads."}
   :ui/saving {:ru "Сохраняется…" :de "Wird gespeichert…" :en "Saving…"}
   :ui/hidden-links {:ru "Не показано связей: {n} — нажмите, чтобы раскрыть их рядом" :de "{n} {n|weitere Verbindung|weitere Verbindungen} nicht gezeigt — antippen, um sie daneben aufzuklappen" :en "{n} more {n|link|links} not shown — tap to open {n|it|them} beside it"}
   :ui/moons-more {:ru "Ещё {n} — нажмите, чтобы раскрыть рядом" :de "{n} weitere — antippen, um sie daneben aufzuklappen" :en "{n} more — tap to open {n|it|them} beside it"}
   :ui/fold-back {:ru "Свернуть обратно" :de "Wieder zuklappen" :en "Fold back"}
   :ui/ego-more {:ru "Ещё {n} — нажмите, чтобы раскрыть дугу" :de "{n} weitere — antippen, um den Bogen aufzuklappen" :en "{n} more — tap to open the arc"}
   :ui/hubs {:ru "Самые связанные" :de "Am stärksten verbunden" :en "Most connected"}
   :ui/hubs-hint {:ru "Темы с наибольшим числом связей — нажмите, чтобы карта встала вокруг неё" :de "Die Themen mit den meisten Verbindungen — antippen, um die Karte darum aufzubauen" :en "The topics with the most links — tap one to build the map around it"}
   :ui/hood-note {:ru "Показаны {n} из {m} тем — рядом с «{title}». «+N» раскрывает скрытое; «Центр здесь» в меню темы — перейти к ней; Ctrl+K — найти любую" :de "{n} von {m} Themen — rund um „{title}“. „+N“ klappt Verborgenes auf; „Hier zentrieren“ im Menü eines Themas geht dorthin; Strg+K findet jedes" :en "Showing {n} of {m} topics — around «{title}». «+N» opens what is hidden; «Centre here» in a topic's menu moves there; Ctrl+K finds any"}
   :ui/levels {:ru "Уровень карты" :de "Ebene der Karte" :en "Map level"}
   :ui/level-universe {:ru "Вселенная" :de "Universum" :en "Universe"}
   :ui/level-galaxy {:ru "Группа" :de "Gruppe" :en "Group"}
   :ui/level-group {:ru "Группа «{name}»" :de "Gruppe „{name}“" :en "Group «{name}»"}
   :ui/level-group-around {:ru "Группа вокруг «{name}»" :de "Gruppe um „{name}“" :en "Group around «{name}»"}
   :ui/level-here {:ru "Вы здесь" :de "Sie sind hier" :en "You are here"}
   :ui/galaxy-size {:ru "тем: {n}" :de "{n} {n|Thema|Themen}" :en "{n} {n|topic|topics}"}
   :ui/galaxy-size-data {:ru "узлов: {n}" :de "{n} Knoten" :en "{n} {n|node|nodes}"}
   :ui/galaxies-loading {:ru "Ищем галактики — на большом графе в первый раз это займёт несколько секунд…" :de "Galaxien werden gesucht — bei einem großen Graphen dauert das beim ersten Mal einige Sekunden…" :en "Computing galaxies — on a big graph the first time takes a few seconds…"}
   :ui/galaxies-failed {:ru "Галактики не получены ({why}). Esc — назад к звёздной системе" :de "Galaxien nicht erhalten ({why}). Esc — zurück zum Sternsystem" :en "Galaxies not received ({why}). Esc — back to the star system"}
   :ui/galaxy-none {:ru "Эта тема не входит ни в одну галактику — у неё слишком мало связей. Esc — назад" :de "Dieses Thema gehört zu keiner Galaxie — es hat zu wenige Verbindungen. Esc — zurück" :en "This topic is in no galaxy — it has too few links. Esc — back"}
   :ui/universe-note-data {:ru "Галактик: {n} · узлов без связей: {unlinked} · в мелких группах: {other}. Нажмите галактику, чтобы открыть её; Esc — назад" :de "{n} {n|Galaxie|Galaxien} · {unlinked} Knoten ohne Verbindung · {other} in kleinen Gruppen. Tippen Sie eine Galaxie an, um sie zu öffnen; Esc — zurück" :en "{n} {n|galaxy|galaxies} · {unlinked} {unlinked|node|nodes} with no link · {other} in small groups. Tap a galaxy to open it; Esc — back"}
   :ui/universe-note {:ru "Галактик: {n} · тем без связей: {unlinked} · в мелких группах: {other}. Нажмите галактику, чтобы открыть её; Esc — назад" :de "{n} {n|Galaxie|Galaxien} · {unlinked} {unlinked|Thema|Themen} ohne Verbindung · {other} in kleinen Gruppen. Tippen Sie eine Galaxie an, um sie zu öffnen; Esc — zurück" :en "{n} {n|galaxy|galaxies} · {unlinked} {unlinked|topic|topics} with no link · {other} in small groups. Tap a galaxy to open it; Esc — back"}
   :ui/galaxy-neighbour {:ru "Галактика «{name}» · связей с ней: {n}" :de "Galaxie „{name}“ · {n} {n|Verbindung|Verbindungen} dorthin" :en "Galaxy «{name}» · {n} {n|link|links} to it"}
   :ui/galaxy-note {:ru "Галактика «{name}»: тем {n}, показаны самые связанные. Нажмите звезду — откроется её звёздная система; круги по краю — соседние галактики, число на линии — связей с ними; подписаны самые связанные звёзды, остальные — при наведении" :de "Galaxie „{name}“: {n} {n|Thema|Themen}, die am stärksten verbundenen gezeigt. Tippen Sie einen Stern an für sein Sternsystem; die Kreise am Rand sind die Nachbargalaxien, die Zahl auf der Linie die Verbindungen zu ihnen; beschriftet sind die am stärksten verbundenen Sterne, die übrigen beim Darüberfahren" :en "Galaxy «{name}»: {n} {n|topic|topics}, the most connected shown. Tap a star for its star system; the discs at the edge are the neighbouring galaxies, the number on the line the links to them; the most connected stars are named, the rest on hover"}
   ;; views (wiki/Views.md): the scene on the map, its bar, the node menu, the saved views
   :ui/views {:ru "Виды" :de "Ansichten" :en "Views"}
   :ui/views-none {:ru "Сохранённых видов пока нет" :de "Noch keine gespeicherten Ansichten" :en "No saved views yet"}
   :ui/views-none-hint {:ru "Соберите вид из меню темы (правый щелчок) или попросите ассистента — и нажмите «Сохранить»." :de "Stellen Sie eine Ansicht über das Menü eines Themas (Rechtsklick) zusammen oder bitten Sie den Assistenten — dann „Speichern“." :en "Make one from a topic's menu (right-click) or ask the assistant — then press Save."}
   :ui/view-menu {:ru "Вид: только эта, соседи, путь…" :de "Ansicht: nur dieses, Nachbarn, Pfad…" :en "View: only this, neighbours, path…"}
   :ui/view-only-this {:ru "Только эта" :de "Nur dieses" :en "Show only this"}
   :ui/view-add-neighbours {:ru "Добавить соседей" :de "Nachbarn hinzufügen" :en "Add neighbours"}
   :ui/view-neighbours-by {:ru "соседи: {rel}" :de "Nachbarn: {rel}" :en "neighbours: {rel}"}
   :ui/view-neighbours {:ru "соседи" :de "Nachbarn" :en "neighbours"}
   :ui/view-path-to {:ru "Путь к…" :de "Pfad zu…" :en "Path to…"}
   :ui/view-path-hint {:ru "Путь от «{title}»: нажмите вторую тему или найдите её (Ctrl+K). Esc — отмена" :de "Pfad von „{title}“: tippen Sie das zweite Thema an oder suchen Sie es (Strg+K). Esc — abbrechen" :en "Path from «{title}»: tap the other topic or find it (Ctrl+K). Esc — cancel"}
   :ui/view-path {:ru "путь → {to}" :de "Pfad → {to}" :en "path → {to}"}
   :ui/view-hide {:ru "Скрыть" :de "Ausblenden" :en "Hide"}
   :ui/view-hidden {:ru "скрыто: {n}" :de "{n} ausgeblendet" :en "{n} hidden"}
   :ui/view-centre {:ru "Центр здесь" :de "Hier zentrieren" :en "Centre here"}
   :ui/view-window {:ru "окрестность «{name}»" :de "Umgebung von „{name}“" :en "around «{name}»"}
   :ui/view-added {:ru "+ ещё {n}" :de "+ {n} weitere" :en "+ {n} more"}
   :ui/view-all {:ru "весь граф" :de "ganzer Graph" :en "whole graph"}
   :ui/view-topics {:ru "тем: {n}" :de "{n} {n|Thema|Themen}" :en "{n} {n|topic|topics}"}
   :ui/view-select {:ru "все «{type}»" :de "alle „{type}“" :en "every «{type}»"}
   :ui/view-cycles {:ru "циклы" :de "Zyklen" :en "cycles"}
   :ui/view-no-cycles {:ru "Циклов нет" :de "Keine Zyklen" :en "No cycles"}
   :ui/view-find-cycles {:ru "Найти циклы" :de "Zyklen finden" :en "Find cycles"}
   :ui/view-all-of-type {:ru "Все узлы типа «{type}»" :de "Alle Knoten vom Typ „{type}“" :en "Every «{type}» node"}
   :ui/view-copy-link {:ru "Копировать ссылку" :de "Link kopieren" :en "Copy link"}
   :ui/view-link-copied {:ru "Ссылка скопирована" :de "Link kopiert" :en "Link copied"}
   :ui/node-copy-link {:ru "Копировать ссылку на этот узел" :de "Link zu diesem Knoten kopieren" :en "Copy link to this node"}
   :ui/view-cycles-by {:ru "циклы по связи «{rel}»" :de "Zyklen über „{rel}“" :en "cycles of «{rel}»"}
   :ui/view-find {:ru "поиск «{q}»" :de "Suche „{q}“" :en "search «{q}»"}
   :ui/view-galaxy {:ru "галактика «{name}»" :de "Galaxie „{name}“" :en "galaxy «{name}»"}
   ;; reviewed (loretile.review): a person looked at it since it last changed
   ;; conversations (loretile.conversations, 2026-12-16): people talk about a node, a link, the graph
   :ui/conversations {:ru "Обсуждения" :de "Diskussionen" :en "Conversations"}
   :ui/conv-heading {:ru " Обсуждения (открыто: {n})" :de " Diskussionen (offen: {n})" :en " Conversations (open: {n})"}
   :ui/conv-start {:ru "Начать обсуждение" :de "Diskussion beginnen" :en "Start a conversation"}
   :ui/conv-discuss-link {:ru "Обсудить эту связь" :de "Diese Verbindung besprechen" :en "Discuss this link"}
   :ui/conv-about-graph {:ru "Обсуждения графа" :de "Diskussionen über diesen Graphen" :en "Conversations about this graph"}
   :ui/conv-graph-empty {:ru "Здесь обсуждают граф целиком: что он охватывает, для чего он, чего в нём не хватает — то, что не относится к одному узлу или связи."
                         :de "Hier geht es um den Graphen als Ganzes: was er umfasst, wofür er da ist, was ihm fehlt — was zu keinem einzelnen Knoten oder keiner Verbindung gehört."
                         :en "Here people talk about the graph as a whole: what it covers, what it is for, what it lacks — anything no single node or link holds."}
   :ui/conv-plus-graph {:ru "+{n} о графе и его видах" :de "+{n} zum Graphen und seinen Ansichten" :en "+{n} about the graph and its views"}
   :ui/conv-mark-title {:ru "Открытое обсуждение — нажмите на узел, чтобы прочитать" :de "Offene Diskussion — Knoten antippen, um sie zu lesen" :en "Open conversation — tap the node to read it"}
   :ui/conv-viewer-read-only {:ru "Вы можете читать обсуждения этого графа, но ваша роль не позволяет в них писать." :de "Sie können die Besprechungen dieses Graphen lesen, Ihre Rolle erlaubt aber nicht, darin zu schreiben." :en "You can read this graph's conversations, but your role does not let you write in them."}
   :ui/conv-demo-read-only {:ru "Пример только для чтения — изменения применяются в его дубликате." :de "Das Beispiel ist schreibgeschützt — Änderungen werden in seinem Duplikat übernommen." :en "The example itself is read-only — changes are applied in a duplicate of it."}
   :ui/conv-card-editor-only {:ru "Изменения в граф вносит только его редактор." :de "Änderungen übernimmt nur, wer diesen Graphen bearbeiten darf." :en "Only an editor of this graph applies changes."}
   :ui/conv-your-name {:ru "Ваше имя — так его увидят коллеги" :de "Ihr Name, so wie Kollegen ihn sehen" :en "Your name, as colleagues will see it"}
   :ui/conv-name-save {:ru "Сохранить имя" :de "Namen speichern" :en "Save name"}
   :ui/conv-placeholder {:ru "Сообщение…" :de "Nachricht…" :en "Message…"}
   :ui/conv-hint {:ru "@ — упомянуть коллегу; Enter — отправить, Shift+Enter — новая строка" :de "@ erwähnt jemanden; Enter sendet, Umschalt+Enter: neue Zeile" :en "@ to mention someone; Enter sends, Shift+Enter: a new line"}
   :ui/conv-send {:ru "Отправить" :de "Senden" :en "Send"}
   :ui/conv-today {:ru "Сегодня" :de "Heute" :en "Today"}
   :ui/conv-yesterday {:ru "Вчера" :de "Gestern" :en "Yesterday"}
   :ui/conv-new-messages {:ru "Новые сообщения" :de "Neue Nachrichten" :en "New messages"}
   :ui/conv-mention-label {:ru "Кого упомянуть" :de "Wen erwähnen" :en "Whom to mention"}
   :ui/conv-resolve {:ru "Закрыть как решённое" :de "Als erledigt markieren" :en "Mark resolved"}
   :ui/conv-reopen {:ru "Открыть снова" :de "Wieder öffnen" :en "Reopen"}
   :ui/conv-open {:ru "открыто" :de "offen" :en "open"}
   :ui/conv-resolved {:ru "решено" :de "erledigt" :en "resolved"}
   :ui/conv-resolved-n {:ru "Решённые ({n})" :de "Erledigte ({n})" :en "Resolved ({n})"}
   :ui/conv-resolved-by {:ru "Решено: {name}, {when}" :de "Erledigt von {name}, {when}" :en "Resolved by {name}, {when}"}
   :ui/conv-ai {:ru "Ассистент" :de "Assistent" :en "Assistant"}
   :ui/conv-source {:ru "Из документа:" :de "Aus dem Dokument:" :en "From the document:"}
   :ui/conv-new {:ru "новое" :de "neu" :en "new"}
   :ui/conv-tab-mentioned {:ru "Упомянули меня" :de "Erwähnt" :en "Mentioned"}
   :ui/conv-tab-mine {:ru "Мои" :de "Meine" :en "Mine"}
   :ui/conv-tab-open {:ru "Открытые" :de "Offen" :en "Open"}
   :ui/conv-tab-resolved {:ru "Решённые" :de "Erledigt" :en "Resolved"}
   :ui/conv-tab-all {:ru "Все" :de "Alle" :en "All"}
   :ui/conv-search {:ru "Найти в обсуждениях" :de "In Diskussionen suchen" :en "Search conversations"}
   :ui/conv-none {:ru "Здесь обсуждений нет." :de "Hier gibt es keine Diskussionen." :en "No conversations here."}
   ;; why a search found a conversation (the server's index: words and meaning)
   :ui/conv-why-words {:ru "слова: {words}" :de "Wörter: {words}" :en "words: {words}"}
   :ui/conv-why-meaning {:ru "похоже по смыслу" :de "ähnlich im Sinn" :en "similar in meaning"}
   :ui/conv-removed {:ru " (удалено)" :de " (entfernt)" :en " (removed)"}
   :ui/conv-on-object {:ru "Материал · {title}" :de "Material · {title}" :en "Material · {title}"}
   :ui/conv-on-item {:ru "Вопрос · {title}" :de "Frage · {title}" :en "Question · {title}"}
   :ui/conv-on-view {:ru "Вид · {title}" :de "Ansicht · {title}" :en "View · {title}"}
   :ui/conv-on-graph {:ru "Весь граф · {title}" :de "Der ganze Graph · {title}" :en "The whole graph · {title}"}
   :ui/conv-open-view {:ru "Открытые обсуждения ({n})" :de "Offene Diskussionen ({n})" :en "Open conversations ({n})"}
   ;; the assistant in a conversation (slice 2)
   :ui/conv-ask {:ru "Спросить ассистента" :de "Den Assistenten fragen" :en "Ask the assistant"}
   :ui/conv-ai-mention {:ru "ассистент" :de "assistent" :en "assistant"}
   :ui/conv-thinking {:ru "Ассистент думает…" :de "Der Assistent denkt nach…" :en "The assistant is thinking…"}
   :ui/conv-ai-failed {:ru "Ассистент не ответил: {why}" :de "Der Assistent hat nicht geantwortet: {why}" :en "The assistant did not answer: {why}"}
   ;; task cards a client posts and a person decides (wiki/Cards.md)
   :ui/tasks-more {:ru "Здесь {n} {n|задача|задачи|задач} с ближайшими сроками, есть ещё." :de "Hier {n} {n|Aufgabe|Aufgaben} mit den nächsten Fristen, es gibt weitere." :en "Here {n} {n|task|tasks} with the nearest deadlines; there are more."}
   :ui/tasks-heading {:ru "Мои задачи ({n})" :de "Meine Aufgaben ({n})" :en "My tasks ({n})"}
   :ui/task-due {:ru "срок: {when}" :de "fällig: {when}" :en "due {when}"}
   :ui/task-late {:ru "просрочено: {when}" :de "überfällig: {when}" :en "overdue: {when}"}
   ;; «Waiting for me» (#/waiting) and its count in the top bar
   :ui/waiting {:ru "Ждёт меня" :de "Wartet auf mich" :en "Waiting for me"}
   :ui/waiting-n {:ru "Ждёт меня: {n}" :de "Wartet auf mich: {n}" :en "Waiting for me: {n}"}
   :ui/waiting-rule {:ru "Решают и отвечают там, куда ведёт строка. Она уходит, когда вы решили или ответили, а не когда прочитали." :de "Entschieden und geantwortet wird dort, wohin die Zeile führt. Sie verschwindet, wenn Sie entschieden oder geantwortet haben, nicht beim Lesen." :en "You decide or answer where a row leads. It goes once you have decided or answered, not once you have read it."}
   :ui/waiting-task {:ru "Задача" :de "Aufgabe" :en "Task"}
   :ui/waiting-release {:ru "Релиз на одобрение" :de "Release zur Freigabe" :en "Release to approve"}
   :ui/waiting-conversation {:ru "Вас упомянули" :de "Sie wurden erwähnt" :en "You were mentioned"}
   :ui/waiting-none {:ru "Вас ничего не ждёт." :de "Nichts wartet auf Sie." :en "Nothing is waiting for you."}
   :ui/waiting-more {:ru "Здесь первые {n}, ждёт больше." :de "Hier die ersten {n}, es warten weitere." :en "The first {n} are here; more are waiting."}
   :ui/task-advice {:ru "Совет ИИ: {o}. Решает человек." :de "Rat der KI: {o}. Ein Mensch entscheidet." :en "AI advice: {o}. A person decides."}
   :ui/proc-diagram-unfold {:ru "Показать схему" :de "Diagramm zeigen" :en "Show the diagram"}
   :ui/proc-diagram-fold {:ru "Свернуть схему" :de "Diagramm einklappen" :en "Fold the diagram"}
   :ui/task-for {:ru "за {name}" :de "für {name}" :en "for {name}"}
   ;; Settings, signed in: absence and a stand-in (E9), channels (E10)
   :ui/absence-heading {:ru "Отсутствие" :de "Abwesenheit" :en "Absence"}
   :ui/absence-lead {:ru "Пока вас нет, ваши задачи получает заместитель — и может их решить." :de "Während Sie abwesend sind, bekommt Ihre Vertretung Ihre Aufgaben — und darf sie entscheiden." :en "While you are away, your stand-in gets your tasks — and may decide them."}
   :ui/absence-from {:ru "С" :de "Von" :en "From"}
   :ui/absence-to {:ru "По" :de "Bis" :en "To"}
   :ui/absence-delegate {:ru "Заместитель" :de "Vertretung" :en "Stand-in"}
   :ui/absence-search {:ru "Найти по имени" :de "Nach Namen suchen" :en "Search by name"}
   :ui/absence-current {:ru "Вас нет с {from} по {to}, замещает {name}" :de "Abwesend von {from} bis {to}, Vertretung: {name}" :en "Away from {from} to {to}, {name} stands in"}
   :ui/absence-clear {:ru "Отменить отсутствие" :de "Abwesenheit beenden" :en "End the absence"}
   :ui/absence-standing-in {:ru "Вы замещаете {name} с {from} по {to}" :de "Sie vertreten {name} von {from} bis {to}" :en "You are standing in for {name} from {from} to {to}"}
   :ui/absence-one-hop {:ru "Замещение не передаётся дальше: задачи тех, кого замещаете вы, к вашему заместителю не попадут." :de "Eine Vertretung wird nicht weitergereicht: die Aufgaben derer, die Sie vertreten, gehen nicht an Ihre eigene Vertretung." :en "Standing in is not passed on: the tasks of those you stand in for do not go to your own stand-in."}
   :ui/channels-heading {:ru "Каналы" :de "Kanäle" :en "Channels"}
   :ui/channels-mail {:ru "Почта" :de "E-Mail" :en "Mail"}
   :ui/channels-mail-hint {:ru "Пусто — адрес, с которым вы вошли: {mail}" :de "Leer — die Adresse Ihrer Anmeldung: {mail}" :en "Empty — the address you signed in with: {mail}"}
   :ui/channels-preferred {:ru "Куда писать" :de "Bevorzugter Kanal" :en "Preferred channel"}
   :ui/channel-loretile {:ru "Loretile" :de "Loretile" :en "Loretile"}
   :ui/channel-mail {:ru "Почта" :de "E-Mail" :en "Mail"}
   :ui/people-refused {:ru "Не сохранено: {why}" :de "Nicht gespeichert: {why}" :en "Not saved: {why}"}
   :ui/task-open-conv {:ru "Открыть обсуждение" :de "Diskussion öffnen" :en "Open the conversation"}
   :ui/task-expired {:ru "Срок истёк — решение не принято." :de "Die Frist ist abgelaufen — nicht entschieden." :en "Past its deadline — not decided."}
   :ui/task-taken {:ru "Уже решено: {name}." :de "Schon entschieden: {name}." :en "Already decided by {name}."}
   :ui/task-withdrawn {:ru "Задача отозвана." :de "Die Aufgabe wurde zurückgezogen." :en "The task was withdrawn."}
   :ui/task-not-allowed {:ru "Эту задачу вам решать нельзя." :de "Diese Aufgabe dürfen Sie nicht entscheiden." :en "You may not decide this task."}
   :ui/task-failed {:ru "Решение не отправлено: {why}" :de "Die Entscheidung wurde nicht gesendet: {why}" :en "The decision was not sent: {why}"}
   :ui/task-line-open {:ru "Задача: {title}" :de "Aufgabe: {title}" :en "Task: {title}"}
   :ui/task-line-decided {:ru "Задача «{title}»: {outcome} — {name}" :de "Aufgabe «{title}»: {outcome} — {name}" :en "Task «{title}»: {outcome} — {name}"}
   :ui/task-line-withdrawn {:ru "Задача «{title}» отозвана" :de "Aufgabe «{title}» zurückgezogen" :en "Task «{title}» withdrawn"}
   :ui/task-line-expired {:ru "Задача «{title}»: срок истёк" :de "Aufgabe «{title}»: Frist abgelaufen" :en "Task «{title}»: past its deadline"}
   :ui/conv-ai-empty {:ru "пустой ответ" :de "leere Antwort" :en "an empty answer"}
   :ui/conv-ai-proposes {:ru "Предлагаю изменения — примите или отклоните каждое." :de "Ich schlage Änderungen vor — übernehmen oder verwerfen Sie jede." :en "I propose changes — accept or discard each."}
   :ui/conv-card-node {:ru "Новый узел: {title}" :de "Neuer Knoten: {title}" :en "New node: {title}"}
   :ui/conv-card-link {:ru "Новая связь: {link}" :de "Neue Verbindung: {link}" :en "New link: {link}"}
   :ui/conv-card-edit {:ru "Изменить «{title}»" :de "«{title}» ändern" :en "Change «{title}»"}
   :ui/conv-card-remove {:ru "Убрать «{title}»" :de "«{title}» entfernen" :en "Remove «{title}»"}
   :ui/conv-card-unlink {:ru "Убрать связь: {link}" :de "Verbindung entfernen: {link}" :en "Remove the link: {link}"}
   :ui/conv-card-accept {:ru "Принять" :de "Übernehmen" :en "Accept"}
   :ui/conv-card-discard {:ru "Отклонить" :de "Verwerfen" :en "Discard"}
   :ui/conv-card-accepted-note {:ru "Принято: {what}" :de "Übernommen: {what}" :en "Accepted: {what}"}
   :ui/conv-card-discarded-note {:ru "Отклонено: {what}" :de "Verworfen: {what}" :en "Discarded: {what}"}
   :ui/conv-card-accepted-by {:ru "Принял(а): {name}" :de "Übernommen von {name}" :en "Accepted by {name}"}
   :ui/conv-card-discarded-by {:ru "Отклонил(а): {name}" :de "Verworfen von {name}" :en "Discarded by {name}"}
   ;; a stale Accept: the server's claim says who decided the card first (nothing written)
   :ui/conv-card-taken-accepted {:ru "{name} уже принял(а) это" :de "{name} hat das bereits übernommen" :en "{name} already accepted this"}
   :ui/conv-card-taken-discarded {:ru "{name} уже отклонил(а) это" :de "{name} hat das bereits verworfen" :en "{name} already discarded this"}
   :ui/conv-card-first {:ru "Сначала примите «{title}»" :de "Zuerst «{title}» übernehmen" :en "Accept «{title}» first"}
   :ui/conv-resolve-with {:ru "Решено этим изменением" :de "Mit dieser Änderung erledigen" :en "Resolve with this change"}
   :ui/view-conversations {:ru "открытые обсуждения" :de "offene Diskussionen" :en "open conversations"}
   :ui/view-unreviewed {:ru "непросмотренные" :de "ungeprüft" :en "unreviewed"}
   :ui/review-mark {:ru "Отметить просмотренным" :de "Als geprüft markieren" :en "Mark reviewed"}
   :ui/review-unmark {:ru "Снять отметку «просмотрено»" :de "Markierung „geprüft“ entfernen" :en "Unmark reviewed"}
   :ui/reviewed-by {:ru "Просмотрено: {who}, {day}" :de "Geprüft von {who} am {day}" :en "Reviewed by {who}, {day}"}
   :ui/reviewed-by-you {:ru "Просмотрено вами, {day}" :de "Von Ihnen geprüft am {day}" :en "Reviewed by you, {day}"}
   :ui/someone {:ru "кто-то" :de "jemand" :en "someone"}
   :ui/not-reviewed {:ru "Ещё никто не просмотрел" :de "Noch von niemandem geprüft" :en "Not reviewed yet"}
   :ui/review-view {:ru "Не просмотрено ({n})" :de "Nicht geprüft ({n})" :en "Not reviewed ({n})"}
   :ui/review-all {:ru "Отметить просмотренными все {n} в этом виде" :de "Alle {n} in dieser Ansicht als geprüft markieren" :en "Mark all {n} in this view reviewed"}
   :ui/review-all-ask {:ru "Отметить просмотренными эти {n} и связи между ними ({m})?" :de "Diese {n} und die {m} {m|Verbindung|Verbindungen} zwischen ihnen als geprüft markieren?" :en "Mark these {n} and the {m} {m|link|links} among them reviewed?"}
   :ui/review-all-yes {:ru "Отметить" :de "Markieren" :en "Mark"}
   :ui/review-marked {:ru "Отмечено просмотренным: {n}" :de "Als geprüft markiert: {n}" :en "Marked reviewed: {n}"}
   :ui/view-hidden-links {:ru "Ещё связей вне вида: {n} — нажмите, чтобы добавить этих соседей" :de "{n} weitere {n|Verbindung|Verbindungen} außerhalb der Ansicht — antippen, um {n|diesen|diese} Nachbarn hinzuzufügen" :en "{n} more {n|link|links} outside the view — tap to add {n|that neighbour|those neighbours}"}
   :ui/view-back {:ru "Назад" :de "Zurück" :en "Back"}
   :ui/view-forward {:ru "Вперёд" :de "Vorwärts" :en "Forward"}
   :ui/view-save {:ru "Сохранить" :de "Speichern" :en "Save"}
   :ui/view-title {:ru "Название вида" :de "Name der Ansicht" :en "The view's title"}
   :ui/view-pinned-label {:ru "Закрепить для всех" :de "Für alle anheften" :en "Pin for everyone"}
   :ui/view-saved {:ru "Вид «{title}» сохранён" :de "Ansicht „{title}“ gespeichert" :en "View «{title}» saved"}
   :ui/view-home {:ru "Домой" :de "Start" :en "Home"}
   :ui/view-home-hint {:ru "Обычная карта графа (Esc дважды); вид не пропадёт — «Назад» вернёт его" :de "Die normale Karte des Graphen (zweimal Esc); die Ansicht geht nicht verloren — „Zurück“ bringt sie wieder" :en "The graph's normal map (Escape twice); the view is not lost — Back returns to it"}
   :ui/view-esc-again {:ru "Esc ещё раз — домой, к обычной карте" :de "Noch einmal Esc — zurück zur normalen Karte" :en "Escape again — Home, the normal map"}
   :ui/view-save-galaxy {:ru "Сохранить как вид" :de "Als Ansicht speichern" :en "Save as view"}
   :ui/view-pin {:ru "Закрепить для всех" :de "Für alle anheften" :en "Pin for everyone"}
   :ui/view-unpin {:ru "Открепить" :de "Lösen" :en "Unpin"}
   :ui/view-ask-again {:ru "Спросить снова" :de "Erneut fragen" :en "Ask again"}
   :ui/view-ask-again-hint {:ru "Спросить помощника снова: «{prompt}»" :de "Den Assistenten erneut fragen: „{prompt}“" :en "Ask the assistant again: «{prompt}»"}
   :ui/view-rename {:ru "Переименовать вид" :de "Ansicht umbenennen" :en "Rename the view"}
   :ui/view-delete {:ru "Удалить вид" :de "Ansicht löschen" :en "Delete the view"}
   :ui/view-delete-confirm {:ru "Удалить вид «{title}»? Граф не изменится." :de "Ansicht „{title}“ löschen? Der Graph bleibt unverändert." :en "Delete the view «{title}»? The graph stays as it is."}
   :ui/view-failed {:ru "Вид не построен: {why}" :de "Ansicht nicht aufgebaut: {why}" :en "The view could not be built: {why}"}
   :ui/view-no-path {:ru "Путь не найден ({why})" :de "Kein Pfad gefunden ({why})" :en "No path found ({why})"}
   :ui/view-missing {:ru "Нет таких тем: {ids}" :de "Diese Themen gibt es nicht: {ids}" :en "No such topics: {ids}"}
   :ui/view-truncated {:ru "Показаны первые {n} из {m} тем" :de "Die ersten {n} von {m} Themen" :en "The first {n} of {m} topics shown"}
   :ui/view-missing-data {:ru "Нет таких узлов: {ids}" :de "Diese Knoten gibt es nicht: {ids}" :en "No such nodes: {ids}"}
   :ui/view-truncated-data {:ru "Показаны первые {n} из {m} узлов" :de "Die ersten {n} von {m} Knoten" :en "The first {n} of {m} nodes shown"}
   ;; the same thing said in every language (novice walk 2026-12-11: ru «нет тем», en «Nothing»)
   :ui/view-empty {:ru "В этом виде нет тем" :de "Diese Ansicht enthält keine Themen" :en "No topics in this view"}
   :ui/view-empty-data {:ru "В этом виде ничего нет" :de "Diese Ansicht ist leer" :en "Nothing in this view"}
   :ui/view-in {:ru "в виде" :de "in der Ansicht" :en "in view"}
   :ui/view-add {:ru "В вид" :de "In die Ansicht" :en "Add to this view"}
   :ui/view-open-alone {:ru "Отдельно" :de "Für sich" :en "Open on its own"}
   :ui/view-scope-hint {:ru "Где искать (Tab переключает)" :de "Wo suchen (Tab wechselt)" :en "Where to search (Tab switches)"}
   :ui/view-scope-view {:ru "Этот вид" :de "Diese Ansicht" :en "This view"}
   :ui/view-scope-graph {:ru "Весь граф" :de "Ganzer Graph" :en "Whole graph"}
   :ui/error-view-not-found {:ru "Вид «{id}» не найден — его удалили или ссылка неверна" :de "Ansicht „{id}“ nicht gefunden — gelöscht oder der Link ist falsch" :en "View «{id}» not found — deleted, or the link is wrong"}
   :ui/error-store-refused {:ru "Правка не принята — граф уже другой: {why}" :de "Die Änderung wurde nicht angenommen — der Graph ist schon anders: {why}" :en "The edit was not accepted — the graph has changed: {why}"}
   :ui/error-storage-full {:ru "Хранилище браузера переполнено — последнее изменение не сохранилось. Экспортируйте граф или удалите старые беседы"
                           :de "Browser-Speicher voll — die letzte Änderung wurde nicht gespeichert. Graph exportieren oder alte Chats löschen"
                           :en "Browser storage is full — the last change was not saved. Export the graph or remove old chats"}
   :ui/remove {:ru "Удалить" :de "Entfernen" :en "Remove"}
   :ui/removed {:ru "Удалено" :de "Entfernt" :en "Removed"}
   :ui/error-duplicate {:ru "Уже предложено или уже есть" :de "Bereits vorgeschlagen oder schon vorhanden" :en "Already proposed or already exists"}
   :ui/error-invalid-schema {:ru "Изменение отклонено — его форма неверна: {detail}"
                              :de "Änderung abgelehnt — ihre Form stimmt nicht: {detail}"
                              :en "Change refused — its shape is wrong: {detail}"}
   ;; a broken shape in words (ui/schema-words): where, and what is wrong
   :ui/schema-missing-key {:ru "нет обязательного поля" :de "Pflichtfeld fehlt" :en "a required field is missing"}
   :ui/schema-extra-key {:ru "лишнее поле" :de "Feld, das nicht dazugehört" :en "a field that does not belong"}
   :ui/schema-unknown-event {:ru "неизвестный вид события" :de "unbekannte Ereignisart" :en "an unknown kind of event"}
   :ui/schema-too-few {:ru "слишком мало элементов" :de "zu wenige Elemente" :en "too few items"}
   :ui/schema-wrong-shape {:ru "не та форма (не операция, которую пишет Loretile)" :de "falsche Form (keine Operation, die Loretile schreibt)" :en "the wrong shape (not an operation Loretile writes)"}
   :ui/schema-wrong-kind {:ru "значение не того вида" :de "Wert der falschen Art" :en "a value of the wrong kind"}
   :ui/schema-invalid {:ru "значение не подходит" :de "Wert passt nicht" :en "the value does not fit"}
   :ui/schema-nth {:ru "№ {n}" :de "Nr. {n}" :en "#{n}"}
   :ui/schema-whole {:ru "событие целиком" :de "das ganze Ereignis" :en "the whole event"}
   :ui/schema-event {:ru "событие {id}" :de "Ereignis {id}" :en "event {id}"}
   :ui/error-details {:ru "Подробности" :de "Details" :en "Details"}
   :ui/import {:ru "Загрузить из файла" :de "Aus Datei laden" :en "Load from a file"}
   :ui/fullscreen {:ru "Во весь экран" :de "Vollbild" :en "Fullscreen"}

   ;; settings page
   :ui/settings {:ru "Настройки" :de "Einstellungen" :en "Settings"}
   :ui/sign-out {:ru "Выйти" :de "Abmelden" :en "Sign out"}
   :ui/general {:ru "Общие" :de "Allgemein" :en "General"}
   :ui/color-theme {:ru "Тема" :de "Design" :en "Theme"}
   :ui/language {:ru "Язык" :de "Sprache" :en "Language"}
   :ui/demo-guide-t {:ru "Руководства по Loretile" :de "Handbücher zu Loretile" :en "Loretile guides"}
   :ui/demo-guide {:ru "два курса о самом Loretile: для вашей команды и для ИТ" :de "zwei Kurse über Loretile selbst: für Ihr Team und für die IT" :en "two courses on Loretile itself: for your team and for IT"}
   :ui/demo-platform-t {:ru "Платформа — продакшен" :de "Plattform — Produktion" :en "Platform — production"}
   :ui/demo-platform {:ru "данные: сервисы, хранилища, команды — на онтологии «Онтология платформы»" :de "Daten: Dienste, Speicher, Teams — auf der «Plattformontologie»" :en "data: services, stores, teams — on the «Platform ontology»"}
   :ui/course-order-label {:ru "Порядок" :de "Reihenfolge" :en "Order"}
   :ui/course-order-none {:ru "без порядка — темы в любом порядке"
                          :de "ohne Reihenfolge — Themen in beliebiger Folge"
                          :en "no order — topics in any order"}
   :ui/course-parts-label {:ru "Части" :de "Teile" :en "Parts"}
   :ui/course-parts-none {:ru "без частей" :de "ohne Teile" :en "no parts"}
   :ui/course-order-gone {:ru "Связи «{rel}», по которой курс выстраивал порядок, в онтологии больше нет — темы идут в порядке целей. Выберите связь и переопубликуйте курс." :de "Die Beziehung „{rel}“, nach der der Kurs seine Reihenfolge bildete, gibt es in der Ontologie nicht mehr — die Themen folgen der Reihenfolge der Ziele. Wählen Sie eine Beziehung und veröffentlichen Sie den Kurs erneut." :en "The relation “{rel}” the course ordered its topics by is no longer in the ontology — topics follow the order of the goals. Choose a relation and republish the course."}
   :ui/demo-learning-model-t {:ru "Обучение" :de "Lernen" :en "Learning"}
   :ui/demo-learning-model {:ru "онтология для курсов: факты, понятия, процедуры, принципы, решения, разделы и заблуждения" :de "Ontologie für Kurse: Fakten, Begriffe, Verfahren, Prinzipien, Urteile, Abschnitte und Fehlvorstellungen" :en "an ontology for courses: facts, concepts, procedures, principles, judgments, sections and misconceptions"}
   :ui/demo-business-model-t {:ru "Бизнес" :de "Geschäft" :en "Business"}
   :ui/demo-business-model {:ru "онтология: процессы и шаги, роли и команды, системы, бизнес-объекты, документы, правила, показатели, инструкции, решения, проблемы" :de "Ontologie: Prozesse und Schritte, Rollen und Teams, Systeme, Geschäftsobjekte, Dokumente, Regeln, Kennzahlen, Anleitungen, Entscheidungen, Probleme" :en "an ontology: processes and steps, roles and teams, systems, business objects, documents, rules, measures, how-tos, decisions, problems"}
   :ui/demo-platform-model-t {:ru "Онтология платформы" :de "Plattformontologie" :en "Platform ontology"}
   :ui/demo-platform-model {:ru "онтология: типы, поля, форматы значений, правила связей" :de "Ontologie: Typen, Felder, Werteformate, Verknüpfungsregeln" :en "an ontology: types, fields, value formats, link rules"}
   :ui/demo-confirm {:ru "Заменить текущий граф демо-графом? Текущий пропадёт — сначала сделайте экспорт."
                     :de "Den aktuellen Graphen durch den Demo-Graphen ersetzen? Der aktuelle geht verloren — vorher exportieren."
                     :en "Replace the current graph with the demo? The current one is lost — export it first."}
   :ui/session-word {:ru "беседа" :de "Chat" :en "chat"}
   :ui/session-now {:ru "сейчас открыта" :de "gerade offen" :en "open now"}
   :ui/theme-light {:ru "Светлая" :de "Hell" :en "Light"}
   :ui/theme-dark {:ru "Тёмная" :de "Dunkel" :en "Dark"}
   :ui/theme-system {:ru "Как в системе" :de "Systemeinstellung" :en "System default"}
   :ui/assistant-heading {:ru " Ассистент" :de " Assistent" :en " Assistant"}
   ;; Settings: which provider serves each task ([:llm :tasks], llm/tasks) — i18n/enum-label "llm-task"
   :ui/llm-task-default {:ru "Всё остальное" :de "Alles andere" :en "Everything else"}
   :ui/llm-task-chat {:ru "Ответы на ваши сообщения" :de "Antworten auf Ihre Nachrichten" :en "Answers to what you type"}
   :ui/llm-task-extract {:ru "Чтение документов в граф" :de "Dokumente in einen Graphen lesen" :en "Reading documents into a graph"}
   :ui/llm-task-design {:ru "Проектирование онтологии" :de "Entwurf einer Ontologie" :en "Designing an ontology"}
   :ui/llm-task-conversation {:ru "Ассистент в обсуждениях" :de "Der Assistent in Diskussionen" :en "The assistant in conversations"}
   :ui/llm-task-course {:ru "Черновики курса" :de "Kursentwürfe" :en "Course drafts"}
   :ui/llm-task-tutor {:ru "Объяснения при учёбе" :de "Erklärungen beim Lernen" :en "Explanations while learning"}
   :ui/llm-task-summary {:ru "Сжатие длинных бесед" :de "Zusammenfassung langer Gespräche" :en "Summaries of long conversations"}

   ;; drawer
   :ui/theme-title {:ru "Тема оформления" :de "Design-Thema" :en "Color theme"}

   ;; rail
   :ui/link {:ru "Связь" :de "Verknüpfung" :en "Link"}
   :ui/course {:ru "Курс" :de "Kurs" :en "Course"}
   :ui/search {:ru "Найти тему, курс или команду (Ctrl+K)" :de "Thema, Kurs oder Befehl finden (Strg+K)" :en "Find a topic, course or command (Ctrl+K)"}
   :ui/search-node {:ru "Найти узел или действие (Ctrl+K)" :de "Knoten oder Befehl finden (Strg+K)" :en "Find a node or a command (Ctrl+K)"}
   :ui/search-type {:ru "Найти тип или действие (Ctrl+K)" :de "Typ oder Befehl finden (Strg+K)" :en "Find a type or a command (Ctrl+K)"}
   :ui/menu {:ru "Меню" :de "Menü" :en "Menu"}

   ;; changesets (wiki/Changesets.md)
   :ui/changesets {:ru "Изменения" :de "Änderungen" :en "Changesets"}
   :ui/changeset-badge {:ru "Изменений: {n}" :de "Änderungen: {n}" :en "Changesets: {n}"}

   ;; the graph as it stood (bitemporal cut)
   :ui/asof {:ru "Каким граф был на дату" :de "Wie der Graph an einem Datum aussah" :en "The graph on a date"}
   :ui/asof-more {:ru "Дополнительно" :de "Mehr" :en "More"}
   :ui/asof-recorded-lead {:ru "Показать только то, что граф успел узнать к этому моменту: правки, внесённые позже задним числом, не покажутся."
                           :de "Nur zeigen, was der Graph bis dahin erfahren hatte: später rückwirkend eingetragene Änderungen bleiben weg."
                           :en "Show only what the graph had been told by then: changes entered later with an earlier date stay out."}
   :ui/asof-recorded {:ru "Известно к" :de "Bekannt bis" :en "Known by"}
   :ui/asof-now {:ru "Сейчас" :de "Jetzt" :en "Now"}
   :ui/asof-banner {:ru "Вы смотрите граф на {at} — правки выключены." :de "Sie sehen den Graphen am {at} — Bearbeiten ist aus." :en "You are looking at the graph on {at} — editing is off."}
   :ui/asof-back {:ru "Вернуться к сейчас" :de "Zurück zu jetzt" :en "Back to now"}
   :ui/error-not-loaded {:ru "Граф ещё загружается — секунду." :de "Der Graph lädt noch — einen Moment." :en "The graph is still loading — one moment."}
   :ui/error-past-view {:ru "Вы смотрите прошлое состояние графа — правки выключены. Нажмите «Вернуться к сейчас»."
                        :de "Sie sehen einen früheren Stand des Graphen — Bearbeiten ist aus. Drücken Sie „Zurück zu jetzt“."
                        :en "You are looking at a past state of the graph — editing is off. Press “Back to now”."}

   ;; link mode hint
   :ui/link-mode-hint {:ru "Режим связи: кликните тему, которая требует, затем ту, без которой она не обходится."
                       :de "Verknüpfungsmodus: Klicken Sie zuerst auf das Thema, das etwas voraussetzt, dann auf das vorausgesetzte Thema."
                       :en "Link mode: click the topic that needs another first, then the topic it needs."}
   ;; the assistant's tools in words (tools/trace-text, i18n/enum-label "tool")
   :ui/tool-search-nodes {:ru "поиск по графу" :de "Suche im Graphen" :en "search the graph"}
   ;; results as handles (loretile.handles)
   :ui/tool-result {:ru "листает большой результат" :de "blättert in einem großen Ergebnis" :en "pages a big result"}
   :ui/tool-result-find {:ru "ищет в большом результате" :de "sucht in einem großen Ergebnis" :en "searches a big result"}
   ;; topic memory (loretile.memory): what kind of thing a kept session remembers
   :ui/memory-kind-decision {:ru "решение" :de "Entscheidung" :en "decision"}
   :ui/memory-kind-question {:ru "открытый вопрос" :de "offene Frage" :en "open question"}
   :ui/memory-kind-contradiction {:ru "противоречие" :de "Widerspruch" :en "contradiction"}
   :ui/memory-kind-accepted {:ru "принято" :de "angenommen" :en "accepted"}
   :ui/memory-kind-candidate {:ru "найдено" :de "gefunden" :en "found"}
   :ui/memory-kind-passage {:ru "цитата" :de "Zitat" :en "quote"}
   ;; a structured fold's headings (context/fold-of)
   :ui/fold-facts {:ru "Факты" :de "Fakten" :en "Facts"}
   :ui/fold-decisions {:ru "Решения" :de "Entscheidungen" :en "Decisions"}
   :ui/fold-open {:ru "Открытые вопросы" :de "Offene Fragen" :en "Open questions"}
   :ui/fold-handles {:ru "Большие результаты" :de "Große Ergebnisse" :en "Big results"}
   :ui/tool-open-node {:ru "узел" :de "Knoten" :en "node"}
   :ui/tool-list-nodes {:ru "список узлов" :de "Knotenliste" :en "list of nodes"}
   :ui/tool-list-edges {:ru "связи" :de "Beziehungen" :en "relations"}
   :ui/tool-describe-ontology {:ru "онтология графа" :de "Ontologie des Graphen" :en "the graph ontology"}
   :ui/tool-check-cqs {:ru "вопросы к графу" :de "Fragen an den Graphen" :en "questions to the graph"}
   :ui/tool-check-model {:ru "проверка онтологии" :de "Ontologieprüfung" :en "ontology check"}
   :ui/tool-list-graphs {:ru "графы" :de "Graphen" :en "graphs"}
   :ui/tool-list-changesets {:ru "наборы изменений" :de "Änderungssätze" :en "changesets"}
   :ui/tool-list-courses {:ru "курсы" :de "Kurse" :en "courses"}
   :ui/tool-learner-gaps {:ru "пробелы ученика" :de "Lücken des Lernenden" :en "learner gaps"}
   :ui/tool-search-catalog {:ru "каталог" :de "Katalog" :en "catalog"}
   :ui/tool-view-show {:ru "показать на карте" :de "auf der Karte zeigen" :en "show on the map"}
   :ui/tool-view-expand {:ru "соседи" :de "Nachbarn" :en "neighbours"}
   :ui/tool-view-path {:ru "пути" :de "Pfade" :en "paths"}
   :ui/tool-view-select {:ru "отбор по типу" :de "Auswahl nach Typ" :en "select by type"}
   :ui/tool-view-find {:ru "поиск для карты" :de "Suche für die Karte" :en "find for the map"}
   :ui/tool-view-cycles {:ru "циклы на карте" :de "Zyklen auf der Karte" :en "cycles on the map"}
   :ui/tool-find-cycles {:ru "циклы" :de "Zyklen" :en "cycles"}
   :ui/tool-view-galaxy {:ru "галактика" :de "Galaxie" :en "galaxy"}
   :ui/tool-view-hide {:ru "скрыть" :de "ausblenden" :en "hide"}
   :ui/tool-view-back {:ru "шаг назад" :de "Schritt zurück" :en "step back"}
   :ui/tool-view-home {:ru "весь граф" :de "ganzer Graph" :en "whole graph"}
   :ui/tool-view-current {:ru "что на карте" :de "was die Karte zeigt" :en "what the map shows"}
   :ui/tool-view-save {:ru "сохранить вид" :de "Ansicht speichern" :en "save the view"}
   :ui/tool-view-list {:ru "виды" :de "Ansichten" :en "views"}
   :ui/tool-view-open {:ru "открыть вид" :de "Ansicht öffnen" :en "open a view"}
   :ui/tool-view-rename {:ru "переименовать вид" :de "Ansicht umbenennen" :en "rename a view"}
   :ui/tool-view-pin {:ru "закрепить вид" :de "Ansicht anheften" :en "pin a view"}
   ;; a demo opens as its original, everyone's, read-only; to change it, duplicate it —
   ;; a new graph with a name of one's own, nothing marks it a copy (2026-12-09)
   :ui/error-demo-read-only {:ru "Этот пример общий для всех, его нельзя изменить. Продублируйте его — получится ваш граф, его можно менять."
                             :de "Dieses Beispiel gehört allen und lässt sich nicht ändern. Duplizieren Sie es — so entsteht Ihr eigener Graph, den Sie ändern können."
                             :en "This example is shared by everyone and cannot be changed. Duplicate it — you get a graph of your own to change."}
   :ui/duplicate {:ru "Дублировать…" :de "Duplizieren…" :en "Duplicate…"}
   :ui/duplicate-heading {:ru "Дублировать «{title}»" :de "„{title}“ duplizieren" :en "Duplicate «{title}»"}
   :ui/error-duplicate-failed {:ru "Граф не продублировался — проверьте соединение и попробуйте ещё раз."
                               :de "Der Graph wurde nicht dupliziert — Verbindung prüfen und erneut versuchen."
                               :en "The graph was not duplicated — check the connection and try again."}
   ;; a new ontology made to include another (Extend, «start from FIBO»): the graph is there, the include is not
   :ui/error-include-failed {:ru "Новая онтология создана, но пока пуста: исходная онтология в неё не включилась. Попробуйте ещё раз — или удалите новую в «Графах»."
                             :de "Die neue Ontologie ist angelegt, aber noch leer: Die Ausgangsontologie ließ sich nicht einbinden. Versuchen Sie es erneut — oder löschen Sie die neue unter „Graphen“."
                             :en "The new ontology was created but is still empty: the one it starts from could not be included. Try again — or delete the new one in Graphs."}
   ;; others changed the open graph while a field of the popup was being typed in
   :ui/remote-changed {:ru "Граф изменили." :de "Der Graph wurde geändert." :en "The graph was changed."}
   :ui/remote-refresh {:ru "Обновить" :de "Aktualisieren" :en "Refresh"}
   :ui/n-courses-1 {:ru "{n} курс"
                    :de "{n} Kurs"
                    :en "{n} course"}
   :ui/n-courses-2 {:ru "{n} курса"
                    :de "{n} Kurse"
                    :en "{n} courses"}
   :ui/n-courses-5 {:ru "{n} курсов"
                    :de "{n} Kurse"
                    :en "{n} courses"}
   :ui/n-materials-1 {:ru "{n} материал"
                      :de "{n} Material"
                      :en "{n} material"}
   :ui/n-materials-2 {:ru "{n} материала"
                      :de "{n} Materialien"
                      :en "{n} materials"}
   :ui/n-materials-5 {:ru "{n} материалов"
                      :de "{n} Materialien"
                      :en "{n} materials"}
   :ui/n-questions-1 {:ru "{n} вопрос"
                      :de "{n} Frage"
                      :en "{n} question"}
   :ui/n-questions-2 {:ru "{n} вопроса"
                      :de "{n} Fragen"
                      :en "{n} questions"}
   :ui/n-questions-5 {:ru "{n} вопросов"
                      :de "{n} Fragen"
                      :en "{n} questions"}
   :ui/n-targets-1 {:ru "{n} цель"
                    :de "{n} Ziel"
                    :en "{n} target"}
   :ui/n-targets-2 {:ru "{n} цели"
                    :de "{n} Ziele"
                    :en "{n} targets"}
   :ui/n-targets-5 {:ru "{n} целей"
                    :de "{n} Ziele"
                    :en "{n} targets"}
   :learn/intro-unordered {:ru "Сначала диагностика по целям курса ({n}). Потом — только то, чего не хватает, и итоговая проверка."
                           :de "Zuerst eine Diagnose über die Kursziele ({n}). Dann nur das, was fehlt — und die Abschlussprüfung."
                           :en "First a diagnostic over the course's targets ({n}). Then only what is missing, and a final check."}
   :learn/plan-lead-unordered {:ru "Только пробелы, в порядке целей курса."
                               :de "Nur die Lücken, in der Reihenfolge der Kursziele."
                               :en "Only the gaps, in the order of the course's targets."}
   :ui/republish-order {:ru "порядок или части курса"
                        :de "Reihenfolge oder Teile des Kurses"
                        :en "the course's order or parts"}
   :ui/republish-what {:ru "Что изменилось: {list}"
                       :de "Was sich geändert hat: {list}"
                       :en "What changed: {list}"}
   :ui/republish-edits {:ru "правки тем курса ({n})"
                        :de "Änderungen an den Themen des Kurses ({n})"
                        :en "edits to the course's topics ({n})"}
   :ui/publish-missing {:ru "«{title}» — нужно: 1 материал и 3 вопроса уровня «{level}» — есть: {have}."
                        :de "„{title}“ — nötig: 1 Material und 3 Fragen auf Niveau „{level}“ — vorhanden: {have}."
                        :en "«{title}» — needs 1 material and 3 questions at level «{level}» — has: {have}."}
   :ui/no-material {:ru "нет материала"
                    :de "kein Material"
                    :en "no material"}
   :ui/course-order-by {:ru "по связи «{rel}» — сначала то, без чего не обойтись"
                        :de "nach „{rel}“ — zuerst das Unverzichtbare"
                        :en "by «{rel}» — what is needed first comes first"}
   :ui/course-parts-by {:ru "группировать по связи «{rel}»"
                        :de "nach „{rel}“ gruppieren"
                        :en "group by «{rel}»"}
   ;; the Graphs view's filter (2026-12-09: «the list is growing fast»)
   :ui/filter-all {:ru "Все" :de "Alle" :en "All"}
   :ui/filter-cases {:ru "Дела" :de "Vorgänge" :en "Cases"}
   :ui/cases-tag {:ru "дела" :de "Vorgänge" :en "cases"}
   :ui/filter-models {:ru "Онтологии" :de "Ontologien" :en "Ontologies"}
   :ui/filter-data {:ru "Данные" :de "Daten" :en "Data"}
   :ui/filter-courses {:ru "Курсы" :de "Kurse" :en "Courses"}
   :ui/filter-examples {:ru "Примеры" :de "Beispiele" :en "Examples"}
   :ui/filter-search {:ru "Найти по названию" :de "Nach Titel suchen" :en "Search by title"}
   :ui/filter-none {:ru "Под этот выбор ни один граф не подходит." :de "Kein Graph passt zu dieser Auswahl." :en "No graph matches this choice."}
   :ui/filter-show-all {:ru "Показать все" :de "Alle zeigen" :en "Show all"}
   ;; one plain line and the one way on (#12: «why can't I edit? what does duplicating do?»)
   :ui/original-read-only-data {:ru "Это общий пример: смотрите свободно. Чтобы менять его, сделайте из него свой граф."
                                :de "Das ist ein gemeinsames Beispiel: Sehen Sie sich frei um. Um es zu ändern, machen Sie daraus Ihren eigenen Graphen."
                                :en "This is a shared example: look around freely. To change it, make a graph of your own from it."}
   ;; an ontology example: no button (Denis 2026-12-24) — where its ways on are, in the graph menu above
   :ui/original-read-only-onto {:ru "Это общая онтология: смотрите свободно. Чтобы строить на ней свою или менять её, откройте меню графа вверху: «Расширить…» или «Скопировать…»."
                                :de "Das ist eine gemeinsame Ontologie: Sehen Sie sich frei um. Um darauf aufzubauen oder sie zu ändern, öffnen Sie oben das Graph-Menü: „Erweitern…“ oder „Abspalten…“."
                                :en "This is a shared ontology: look around freely. To build on it or change it, open the graph menu above: «Extend…» or «Fork…»."}
   :ui/original-read-only-onto-fork {:ru "Это общая онтология: смотрите свободно. Чтобы менять её, откройте меню графа вверху: «Скопировать…»."
                                     :de "Das ist eine gemeinsame Ontologie: Sehen Sie sich frei um. Um sie zu ändern, öffnen Sie oben das Graph-Menü: „Abspalten…“."
                                     :en "This is a shared ontology: look around freely. To change it, open the graph menu above: «Fork…»."}
   :ui/original-read-only {:ru "Это общий пример: смотрите свободно. Чтобы менять его или собирать курсы, сделайте из него свой граф."
                           :de "Das ist ein gemeinsames Beispiel: Sehen Sie sich frei um. Um es zu ändern oder Kurse zu bauen, machen Sie daraus Ihren eigenen Graphen."
                           :en "This is a shared example: look around freely. To change it or make courses, make a graph of your own from it."}
   ;; the banner's button: «Дублировать…»'s naming form, said as what it gives
   :ui/make-own {:ru "Сделать свой граф…" :de "Eigenen Graphen anlegen…" :en "Make my own graph…"}
   ;; beside it: the «new graph» form with the example's ontology chosen
   :ui/start-on-ontology {:ru "Начать с пустого графа на этой онтологии…" :de "Leeren Graphen auf dieser Ontologie anlegen…" :en "Start with an empty graph on this ontology…"}
   ;; an ontology's two ways on (2026-12-24): EXTEND — a new ontology that includes this one's
   ;; published version; FORK — an independent copy (ru «Скопировать»: a plain word, where «форк»
   ;; is a developer's and «ответвить» would sound like Extend)
   :ui/extend {:ru "Расширить…" :de "Erweitern…" :en "Extend…"}
   :ui/fork {:ru "Скопировать…" :de "Abspalten…" :en "Fork…"}
   :ui/extend-tip {:ru "Расширить — своя онтология поверх этой" :de "Erweitern — eine eigene Ontologie auf dieser aufbauen" :en "Extend — build your own ontology on this one"}
   :ui/fork-tip {:ru "Скопировать — независимая копия, чтобы её менять" :de "Abspalten — eine unabhängige Kopie zum Ändern" :en "Fork — an independent copy to change"}
   :ui/extend-heading {:ru "Расширить «{title}»" :de "„{title}“ erweitern" :en "Extend «{title}»"}
   :ui/fork-heading {:ru "Скопировать «{title}» для изменений" :de "„{title}“ abspalten" :en "Fork «{title}»"}
   :ui/extend-name {:ru "{title} — расширение" :de "{title} – Erweiterung" :en "{title} — extension"}
   :ui/rebind-open {:ru "Сменить онтологию…" :de "Ontologie wechseln…" :en "Change the ontology…"}
   :ui/rebind-heading {:ru "Перенести граф на другую онтологию" :de "Den Graphen auf eine andere Ontologie übertragen" :en "Move the graph onto another ontology"}
   :ui/rebind-lead {:ru "Узлы, их поля и связи останутся. Поменяется онтология, по которой граф описан, и типы узлов, которых в ней нет. Ничего не записывается, пока вы не нажмёте «Сменить»."
                    :de "Knoten, ihre Felder und Verknüpfungen bleiben. Es ändern sich die Ontologie, nach der der Graph beschrieben ist, und die Knotentypen, die sie nicht hat. Nichts wird gespeichert, bevor Sie „Wechseln“ drücken."
                    :en "Nodes, their fields and links stay. What changes is the ontology the graph is described by, and the node types it lacks. Nothing is stored until you press «Change»."}
   :ui/rebind-undoable {:ru "Потом это можно отменить." :de "Danach lässt es sich rückgängig machen." :en "It can be undone after."}
   :ui/rebind-one-way {:ru "Вернуть граф на прежнюю онтологию вы не сможете: у вас нет к ней доступа." :de "Zurück auf die bisherige Ontologie können Sie den Graphen nicht bringen: Sie haben keinen Zugriff darauf." :en "You will not be able to move it back: you have no access to the ontology it is on now."}
   :ui/rebind-target {:ru "Новая онтология:" :de "Neue Ontologie:" :en "New ontology:"}
   :ui/rebind-no-models {:ru "Других онтологий пока нет. Сделайте новую онтологию в «Графах» или откройте онтологию-пример — откроется ваша копия."
                         :de "Noch gibt es keine anderen Ontologien. Legen Sie unter „Graphen“ eine neue Ontologie an oder öffnen Sie eine Beispielontologie — es öffnet sich Ihre Kopie."
                         :en "There are no other ontologies yet. Make a new ontology in «Graphs», or open an example ontology — your own copy opens."}
   :ui/rebind-types {:ru "Этих типов в новой онтологии нет — чем станут их узлы:" :de "Diese Typen hat die neue Ontologie nicht — was aus ihren Knoten wird:" :en "The new ontology lacks these types — what their nodes become:"}
   :ui/rebind-type {:ru "«{type}» — узлов: {n}" :de "„{type}“ — Knoten: {n}" :en "«{type}» — nodes: {n}"}
   :ui/rebind-choose {:ru "— выберите тип —" :de "— Typ wählen —" :en "— choose a type —"}
   :ui/rebind-ok {:ru "Ничего не ломается: узлы, их поля и связи подходят к новой онтологии." :de "Nichts geht kaputt: Knoten, ihre Felder und Verknüpfungen passen zur neuen Ontologie." :en "Nothing breaks: the nodes, their fields and links fit the new ontology."}
   :ui/rebind-breaks {:ru "Перенос сломал бы данные. Сначала исправьте:" :de "Die Übertragung würde Daten zerstören. Beheben Sie zuerst:" :en "The move would break data. Fix this first:"}
   :ui/rebind-go {:ru "Сменить" :de "Wechseln" :en "Change"}
   :ui/rebind-done {:ru "Граф теперь на онтологии «{title}»" :de "Der Graph ist jetzt auf der Ontologie „{title}“" :en "The graph is now on the ontology «{title}»"}
   :ui/rebind-unmapped {:ru "Выберите, чем станут узлы типа «{type}»." :de "Wählen Sie, was aus den Knoten des Typs „{type}“ wird." :en "Choose what the nodes of type «{type}» become."}
   :ui/rebind-lost-relation {:ru "Связей «{rel}» ({n}) в новой онтологии нет: добавьте такую связь в онтологию или удалите эти связи."
                             :de "Verknüpfungen „{rel}“ ({n}) gibt es in der neuen Ontologie nicht: Fügen Sie der Ontologie diese Verknüpfung hinzu oder löschen Sie diese Verknüpfungen."
                             :en "The new ontology has no «{rel}» links ({n}): add that link to the ontology, or remove these links."}
   ;; the new model a shared example (read-only): never «add it to the model» — duplicate it
   :ui/rebind-lost-relation-ro {:ru "Связей «{rel}» ({n}) в новой онтологии нет. Это общий пример, его нельзя менять: чтобы добавить такую связь, продублируйте онтологию и переходите на копию — или удалите эти связи."
                                :de "Verknüpfungen „{rel}“ ({n}) gibt es in der neuen Ontologie nicht. Es ist ein gemeinsames Beispiel und lässt sich nicht ändern: Um diese Verknüpfung hinzuzufügen, duplizieren Sie die Ontologie und wechseln Sie auf die Kopie — oder löschen Sie diese Verknüpfungen."
                                :en "The new ontology has no «{rel}» links ({n}). It is a shared example and cannot be changed: to add that link, duplicate the ontology and move onto the copy — or remove these links."}
   :ui/rebind-misfit-edge-ro {:ru "«{from}» —{rel}→ «{to}»: в новой онтологии эта связь не соединяет «{a}» и «{b}». Выберите другой тип; чтобы поправить связь, продублируйте онтологию — пример нельзя менять."
                              :de "„{from}“ —{rel}→ „{to}“: In der neuen Ontologie verbindet diese Verknüpfung „{a}“ und „{b}“ nicht. Wählen Sie einen anderen Typ; um die Verknüpfung anzupassen, duplizieren Sie die Ontologie — ein Beispiel lässt sich nicht ändern."
                              :en "«{from}» —{rel}→ «{to}»: in the new ontology this link does not join «{a}» and «{b}». Choose another type; to fix the link, duplicate the ontology — an example cannot be changed."}
   :ui/rebind-misfit-edge {:ru "«{from}» —{rel}→ «{to}»: в новой онтологии эта связь не соединяет «{a}» и «{b}». Выберите другой тип или поправьте связь в онтологии."
                           :de "„{from}“ —{rel}→ „{to}“: In der neuen Ontologie verbindet diese Verknüpfung „{a}“ und „{b}“ nicht. Wählen Sie einen anderen Typ oder passen Sie die Verknüpfung in der Ontologie an."
                           :en "«{from}» —{rel}→ «{to}»: in the new ontology this link does not join «{a}» and «{b}». Choose another type, or fix the link in the ontology."}
   :ui/rebind-untyped {:ru "У некоторых узлов нет типа — дайте им тип." :de "Einige Knoten haben keinen Typ — geben Sie ihnen einen." :en "Some nodes have no type — give them one."}
   :ui/material-text-label {:ru "Текст материала — его прочтёт тот, кто учится"
                            :de "Text des Materials — ihn liest, wer lernt"
                            :en "The material's text — what a learner reads"}
   :tour/legend-data {:ru "Зелёный узел с листом — готов к публикации (1 материал + 3 вопроса). Коричневый с карандашом — наполняется. Янтарный с часами — источник изменился, нужна проверка. Пунктирное кольцо — предложение ассистента, ещё не принято."
                      :de "Grüner Knoten mit Blatt: veröffentlichbar (1 Material + 3 Fragen). Braun mit Stift: wird gefüllt. Bernstein mit Uhr: Quelle geändert, Prüfung nötig. Gestrichelter Ring: Vorschlag des Assistenten, noch nicht angenommen."
                      :en "A green node with a sheet: ready to publish (1 material + 3 questions). Brown with a pencil: being filled. Amber with a clock: its source changed, needs review. Dashed ring: an assistant proposal, not yet accepted."}
   :ui/material-change-data {:ru "Смысл изменился — зависимые узлы на проверку"
                             :de "Bedeutung geändert — abhängige Knoten zur Prüfung"
                             :en "Meaning changed — dependent nodes to review"}
   :ui/split-open-data {:ru "Разделить узел…"
                        :de "Knoten aufteilen…"
                        :en "Split the node…"}
   :ui/deprecate-data {:ru "Пометить устаревшим"
                       :de "Als veraltet markieren"
                       :en "Mark deprecated"}
   :ui/deprecated-note-data {:ru "Устарел: остаётся на карте и в истории, в курсы больше не публикуется."
                             :de "Veraltet: bleibt auf der Karte und in der Historie, wird nicht mehr in Kurse veröffentlicht."
                             :en "Deprecated: it stays on the map and in history, and is never published in a course again."}
   :ui/tracker-open-data {:ru "Какие узлы ещё не готовы к публикации"
                          :de "Welche Knoten noch nicht veröffentlichbar sind"
                          :en "Which nodes are not ready to publish yet"}
   :ui/view-filter {:ru "фильтр «{f}»" :de "Filter „{f}“" :en "filter «{f}»"}
   :ui/fx-saved {:ru "Фильтры" :de "Filter" :en "Filters"}
   :ui/fx-new {:ru "Новый фильтр…" :de "Neuer Filter…" :en "New filter…"}
   :ui/fx-clear {:ru "Сбросить фильтр" :de "Filter zurücksetzen" :en "Clear filter"}
   :ui/fx-by-field {:ru "По полю ›" :de "Nach Feld ›" :en "By field ›"}
   :ui/fx-back {:ru "‹ Фильтры" :de "‹ Filter" :en "‹ Filters"}
   :ui/fx-none {:ru "Сохранённых фильтров пока нет. Напишите свой или попросите ассистента." :de "Noch keine gespeicherten Filter. Schreiben Sie einen oder fragen Sie den Assistenten." :en "No saved filters yet. Write one, or ask the assistant."}
   :ui/fx-title {:ru "Название фильтра" :de "Name des Filters" :en "Filter name"}
   :ui/fx-text {:ru "Условие фильтра" :de "Filterbedingung" :en "Filter condition"}
   :ui/fx-placeholder {:ru "type = Service and team = \"alpha\"" :de "type = Service and team = \"alpha\"" :en "type = Service and team = \"alpha\""}
   :ui/fx-fits {:ru "Подходит к онтологии." :de "Passt zur Ontologie." :en "Fits the ontology."}
   :ui/fx-apply {:ru "Показать на карте" :de "Auf der Karte zeigen" :en "Show on the map"}
   :ui/fx-save {:ru "Сохранить" :de "Speichern" :en "Save"}
   :ui/fx-cancel {:ru "Отмена" :de "Abbrechen" :en "Cancel"}
   :ui/fx-edit {:ru "Изменить" :de "Bearbeiten" :en "Edit"}
   :ui/fx-delete {:ru "Удалить" :de "Löschen" :en "Delete"}
   :ui/fx-broken {:ru "Не подходит к онтологии: {why}" :de "Passt nicht zur Ontologie: {why}" :en "No longer fits the ontology: {why}"}
   :ui/fx-quick {:ru "Подсветить по полю" :de "Nach Feld hervorheben" :en "Highlight by field"}
   :ui/view-query {:ru "запрос: {q}" :de "Abfrage: {q}" :en "query: {q}"}
   :ui/view-problems {:ru "Ничего не найдено: {why}" :de "Nichts gefunden: {why}" :en "Nothing found: {why}"}
   :ui/query-btn {:ru "Запрос" :de "Abfrage" :en "Query"}
   :ui/query-new {:ru "Новый вид запросом…" :de "Neue Ansicht per Abfrage…" :en "New view from a query…"}
   :ui/query-title {:ru "Вид запросом" :de "Ansicht per Abfrage" :en "View as a query"}
   :ui/query-text {:ru "Текст запроса" :de "Text der Abfrage" :en "Query text"}
   :ui/query-placeholder {:ru "MATCH (s:Service)-[:calls]->(t) RETURN s, t" :de "MATCH (s:Service)-[:calls]->(t) RETURN s, t" :en "MATCH (s:Service)-[:calls]->(t) RETURN s, t"}
   :ui/query-run {:ru "Показать" :de "Zeigen" :en "Show"}
   :ui/query-help {:ru "Как писать" :de "Wie schreiben" :en "How to write one"}
   :ui/query-example {:ru "(a:Тип) — узел типа; -[:связь]-> — связь; *1..3 — от 1 до 3 шагов;\nWHERE: = <> < > IN [..] IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR, NOT EXISTS { … };\nRETURN — что показать; RETURN a.поле, count(*) — таблица с числами;\nу каждого узла есть title, id, reviewed. Типы и связи — по имени или по-русски, как ниже."
                      :de "(a:Typ) — ein Knoten des Typs; -[:beziehung]-> — eine Verbindung; *1..3 — 1 bis 3 Schritte;\nWHERE: = <> < > IN [..] IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR, NOT EXISTS { … };\nRETURN — was zu zeigen ist; RETURN a.feld, count(*) — eine Tabelle mit Zahlen;\njeder Knoten hat title, id, reviewed. Typen und Verbindungen beim Namen oder beim Titel, wie unten."
                      :en "(a:Type) — a node of a type; -[:relation]-> — a link; *1..3 — 1 to 3 steps;\nWHERE: = <> < > IN [..] IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR, NOT EXISTS { … };\nRETURN — what to show; RETURN a.field, count(*) — a table of numbers;\nevery node has title, id, reviewed. Types and relations by name or by title, as below."}
   :ui/query-count-example {:ru "MATCH (a) RETURN labels(a) AS тип, count(*) AS сколько" :de "MATCH (a) RETURN labels(a) AS typ, count(*) AS anzahl" :en "MATCH (a) RETURN labels(a) AS type, count(*) AS n"}
   :ui/fx-example {:ru "поле = \"значение\" — условие на узел; type = Тип — его тип;\n= <> < > IN (..) IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR;\nEXISTS { (n)-[:связь]->() } — есть такая связь." :de "feld = \"wert\" — eine Bedingung an den Knoten; type = Typ — sein Typ;\n= <> < > IN (..) IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR;\nEXISTS { (n)-[:beziehung]->() } — eine solche Verbindung besteht." :en "field = \"value\" — a condition on the node; type = Type — its type;\n= <> < > IN (..) IS NULL, STARTS WITH, CONTAINS, NOT, AND, OR;\nEXISTS { (n)-[:relation]->() } — such a link exists."}
   :ui/fx-name-to-save {:ru "Чтобы сохранить фильтр, дайте ему название." :de "Um den Filter zu speichern, geben Sie ihm einen Namen." :en "Give the filter a name to save it."}
   :ui/fx-shared {:ru "Сохранённый фильтр видят все, у кого есть доступ к графу, в котором он сохранён." :de "Einen gespeicherten Filter sehen alle, die auf den Graphen Zugriff haben, in dem er gespeichert wurde." :en "Everyone with access to the graph a filter was saved on sees it."}
   :ui/fx-delete-ask {:ru "Удалить этот фильтр?" :de "Diesen Filter löschen?" :en "Delete this filter?"}
   :ui/fx-applied {:ru "Применён" :de "Angewendet" :en "Applied"}
   :ui/watch-started {:ru "Слежу: когда узлы изменятся, напишу в «Обсуждениях» с упоминанием вас." :de "Beobachtet: Ändern sich die Knoten, steht es unter «Diskussionen», mit Erwähnung von Ihnen." :en "Watching: when its nodes change, you are mentioned in Conversations."}
   :ui/query-ask {:ru "Или скажите словами, что показать, — ассистент напишет запрос" :de "Oder sagen Sie in Worten, was zu zeigen ist — der Assistent schreibt die Abfrage" :en "Or say in words what to show — the assistant writes the query"}
   :ui/fx-words-types {:ru "Типы и их поля" :de "Typen und ihre Felder" :en "Types and their fields"}
   :ui/fx-words-relations {:ru "Связи" :de "Verbindungen" :en "Relations"}
   :ui/error-bad-query {:ru "Запрос не подходит к онтологии: {detail}" :de "Die Abfrage passt nicht zur Ontologie: {detail}" :en "The query does not fit the ontology: {detail}"}
   :ui/cq-as-query {:ru "Задать запросом" :de "Als Abfrage stellen" :en "Ask it as a query"}
   :ui/cq-query-hint {:ru "Напишите запрос, который находит узлы БЕЗ ответа: каждый найденный считается пробелом. Образец — в поле, в словах этого графа." :de "Schreiben Sie eine Abfrage, die die Knoten OHNE Antwort findet: jeder gefundene zählt als Lücke. Ein Muster steht im Feld, in den Wörtern dieses Graphen." :en "Write a query that finds the nodes WITHOUT an answer: each one it finds counts as a gap. The field shows a sample in this graph's words."}
   :ui/cq-query-none {:ru "ответ есть везде" :de "überall beantwortet" :en "answered everywhere"}
   :ui/cq-query-gaps {:ru "без ответа: {n} — " :de "ohne Antwort: {n} — " :en "without an answer: {n} — "}
   :ui/cq-query-broken {:ru "Онтология больше не отвечает на этот запрос: {why}" :de "Die Ontologie beantwortet diese Abfrage nicht mehr: {why}" :en "The ontology no longer answers this query: {why}"}
   :ui/query-table-more {:ru "Показаны первые 200 строк из {n}." :de "Die ersten 200 von {n} Zeilen." :en "The first 200 of {n} rows."}
   :ui/watch-report-nodes {:ru "когда узлы приходят и уходят" :de "wenn Knoten hinzukommen oder gehen" :en "when nodes come in or go"}
   :ui/watch-report-changes {:ru "и когда узел меняется" :de "und wenn sich ein Knoten ändert" :en "and when a node changes"}
   :ui/watch-report-count {:ru "когда их число" :de "wenn ihre Zahl" :en "when their number is"}
   :ui/watch-report-count-is {:ru "когда их число {op} {n}" :de "wenn ihre Zahl {op} {n} ist" :en "when their number is {op} {n}"}
   :ui/watch {:ru "Следить" :de "Beobachten" :en "Watch"}
   :ui/unwatch {:ru "Не следить" :de "Nicht mehr beobachten" :en "Stop watching"}
   :ui/watch-author {:ru "Наблюдение" :de "Beobachtung" :en "Watch"}
   :ui/watch-open-view {:ru "Открыть вид" :de "Ansicht öffnen" :en "Open the view"}
   :ui/watch-said-view {:ru "В виде «{title}» изменились узлы." :de "In der Ansicht „{title}“ haben sich die Knoten geändert." :en "The nodes of the view «{title}» changed."}
   :ui/watch-said-question {:ru "У вопроса «{title}» изменились узлы без ответа." :de "Bei der Frage „{title}“ haben sich die unbeantworteten Knoten geändert." :en "The nodes without an answer to «{title}» changed."}
   :ui/watch-added {:ru "Добавились ({n}):" :de "Neu ({n}):" :en "Came in ({n}):"}
   :ui/watch-changed {:ru "Изменились ({n}):" :de "Geändert ({n}):" :en "Changed ({n}):"}
   :ui/watch-said-count {:ru "В «{title}» теперь {n} — это {op} {line}." :de "In „{title}“ sind jetzt {n} — das ist {op} {line}." :en "«{title}» now has {n} — that is {op} {line}."}
   :ui/watch-said-count-back {:ru "В «{title}» теперь {n} — уже не {op} {line}." :de "In „{title}“ sind jetzt {n} — nicht mehr {op} {line}." :en "«{title}» now has {n} — no longer {op} {line}."}
   :ui/watch-removed {:ru "Ушли ({n}):" :de "Weg ({n}):" :en "Went ({n}):"}
   :ui/cmp-btn {:ru "Сравнить" :de "Vergleichen" :en "Compare"}
   :ui/cmp-title {:ru "Что изменилось с даты" :de "Was sich seit dem Datum geändert hat" :en "What changed since a date"}
   :ui/cmp-since {:ru "Как было записано на" :de "Wie erfasst am" :en "As recorded on"}
   :ui/cmp-summary {:ru "Было {then}, стало {now}: добавились {a}, ушли {r}, изменились {c}." :de "Vorher {then}, jetzt {now}: {a} neu, {r} weg, {c} geändert." :en "Then {then}, now {now}: {a} came in, {r} went, {c} changed."}
   :ui/cmp-added {:ru "Добавились:" :de "Neu:" :en "Came in:"}
   :ui/cmp-removed {:ru "Ушли:" :de "Weg:" :en "Went:"}
   :ui/cmp-changed {:ru "Изменились:" :de "Geändert:" :en "Changed:"}
   :ui/cmp-then {:ru "Как было записано на {date}:" :de "Wie am {date} erfasst:" :en "As recorded on {date}:"}
   :ui/cmp-now {:ru "Как сейчас:" :de "Jetzt:" :en "Now:"}
   :ui/act-btn {:ru "Изменить {n}…" :de "{n} ändern…" :en "Change {n}…"}
   :ui/act-title {:ru "Изменить узлы вида: {n}" :de "Knoten der Ansicht ändern: {n}" :en "Change the view's nodes: {n}"}
   :ui/act-field {:ru "Задать поле" :de "Feld setzen" :en "Set a field"}
   :ui/act-type {:ru "Сменить тип" :de "Typ ändern" :en "Change the type"}
   :ui/act-link {:ru "Связать каждый с узлом" :de "Jeden mit einem Knoten verknüpfen" :en "Link each to a node"}
   :ui/act-pick-field {:ru "Какое поле" :de "Welches Feld" :en "Which field"}
   :ui/act-pick-type {:ru "Какой тип" :de "Welcher Typ" :en "Which type"}
   :ui/act-pick-relation {:ru "Какая связь" :de "Welche Verknüpfung" :en "Which link"}
   :ui/act-pick-value {:ru "Какое значение" :de "Welcher Wert" :en "Which value"}
   :ui/act-more-like {:ru "— и ещё {n} так же" :de "— und {n} weitere ebenso" :en "— and {n} more like it"}
   :ui/act-clear {:ru "— убрать поле —" :de "— Feld entfernen —" :en "— take the field off —"}
   :ui/act-out {:ru "от каждого к узлу" :de "von jedem zum Knoten" :en "from each to the node"}
   :ui/act-in {:ru "от узла к каждому" :de "vom Knoten zu jedem" :en "from the node to each"}
   :ui/act-target {:ru "Найти узел" :de "Knoten suchen" :en "Find the node"}
   :ui/act-apply {:ru "Изменить {n}" :de "{n} ändern" :en "Change {n}"}
   :ui/act-confirm {:ru "Изменить {n} {n|узел|узла|узлов} одним действием? Его можно отменить целиком." :de "{n} Knoten in einem Schritt ändern? Er lässt sich ganz rückgängig machen." :en "Change {n} {n|node|nodes} as one? It can be undone as a whole."}
   :ui/act-do {:ru "Записать" :de "Schreiben" :en "Write"}
   :ui/act-too-many {:ru "В виде больше {n} узлов: сузьте его, чтобы изменить их одним действием." :de "Die Ansicht hat mehr als {n} Knoten: schränken Sie sie ein, um sie in einem Schritt zu ändern." :en "The view has more than {n} nodes: narrow it to change them as one."}
   :ui/act-nothing {:ru "Менять нечего." :de "Nichts zu ändern." :en "Nothing to change."}
   :ui/act-would-not-fit {:ru "Не подошло бы — ничего не записано ({n}):" :de "Würde nicht passen — nichts geschrieben ({n}):" :en "Would not fit — nothing written ({n}):"}
   :ui/act-view-changed {:ru "Вид изменился: теперь в нём {n}. Спросить заново?" :de "Die Ansicht hat sich geändert: jetzt {n}. Neu fragen?" :en "The view changed: it now has {n}. Ask again?"}
   :ui/act-confirm-clear {:ru "Убрать поле «{field}» у {n} {n|узла|узлов|узлов} одним действием? Его можно отменить целиком." :de "Das Feld „{field}“ bei {n} Knoten in einem Schritt entfernen? Er lässt sich ganz rückgängig machen." :en "Take the field «{field}» off {n} {n|node|nodes} as one? It can be undone as a whole."}
   :ui/watch-ended {:ru "Наблюдение закончилось: {why}." :de "Die Beobachtung ist beendet: {why}." :en "The watch ended: {why}."}
   :ui/watch-problem {:ru "Наблюдение не может следить за этим: {why}." :de "Die Beobachtung kann dem nicht folgen: {why}." :en "The watch cannot follow it: {why}."}
   :ui/watch-more {:ru "и ещё {n}" :de "und {n} weitere" :en "and {n} more"}
   ;; the query language's problems (loretile.query/messages, worded by filters/problem-text)
   :q/too-long {:ru "длиннее {max} символов" :de "länger als {max} Zeichen" :en "longer than {max} characters"}
   :q/too-many-words {:ru "больше {max} слов, значений и знаков" :de "mehr als {max} Wörter, Werte und Zeichen" :en "more than {max} words, values and signs"}
   :q/too-many-conditions {:ru "больше {max} условий (AND, OR, NOT, скобки)" :de "mehr als {max} Bedingungen (AND, OR, NOT, Klammern)" :en "more than {max} conditions (AND, OR, NOT, brackets)"}
   :q/too-deep {:ru "скобки вложены глубже {max}" :de "Klammern sind mehr als {max}-fach verschachtelt" :en "brackets nested more than {max} deep"}
   :q/long-word {:ru "значение или имя здесь не длиннее {max} символов" :de "ein Wert oder Name hat hier höchstens {max} Zeichen" :en "a value or a name here has at most {max} characters"}
   :q/long-pattern {:ru "шаблон LIKE не длиннее {max} символов" :de "ein LIKE-Muster hat höchstens {max} Zeichen" :en "a LIKE pattern has at most {max} characters"}
   :q/too-many-parts {:ru "вид соединяет не больше {max} запросов" :de "eine Ansicht verbindet höchstens {max} Abfragen" :en "a view joins at most {max} queries"}
   :q/empty-query {:ru "пустой запрос: MATCH (n) RETURN n" :de "eine leere Abfrage: MATCH (n) RETURN n" :en "an empty query: MATCH (n) RETURN n"}
   :q/empty-filter {:ru "пустой фильтр: team = \"alpha\"" :de "ein leerer Filter: team = \"alpha\"" :en "an empty filter: team = \"alpha\""}
   :q/reserved-word {:ru "«{word}» — слово языка: поле или имя с таким названием пишется так: `{word}`" :de "«{word}» ist ein Wort der Sprache: ein Feld oder Name dieses Namens wird `{word}` geschrieben" :en "«{word}» is a word of the language: a field or a name so called is written `{word}`"}
   :q/long-number {:ru "число здесь — не длиннее 9 цифр" :de "eine Zahl hat hier höchstens 9 Ziffern" :en "a number here has at most 9 digits"}
   :q/ends-early {:ru "текст обрывается — допишите его" :de "der Text bricht ab — schreiben Sie ihn zu Ende" :en "it breaks off: finish it"}
   :q/cannot-read {:ru "не получается читать дальше «{at}»" :de "ab «{at}» nicht lesbar" :en "cannot read on from «{at}»"}
   :q/cannot-read-expected {:ru "не получается читать дальше «{at}» — ожидалось: {expected}" :de "ab «{at}» nicht lesbar — erwartet: {expected}" :en "cannot read on from «{at}» — expected {expected}"}
   :q/cannot-read-expected-name {:ru "не получается читать дальше «{at}» — ожидалось: {tokens}, имя или значение" :de "ab «{at}» nicht lesbar — erwartet: {tokens}, ein Name oder ein Wert" :en "cannot read on from «{at}» — expected {expected}"}
   :q/cannot-read-name {:ru "не получается читать дальше «{at}» — ожидалось имя или значение" :de "ab «{at}» nicht lesbar — erwartet: ein Name oder ein Wert" :en "cannot read on from «{at}» — expected {expected}"}
   :q/reviewed-yes-no {:ru "reviewed — это да или нет" :de "reviewed ist ja oder nein" :en "reviewed is yes or no"}
   :q/filter-no-field {:ru "нет поля «{field}»" :de "kein Feld «{field}»" :en "no field «{field}»"}
   :q/filter-no-field-has {:ru "нет поля «{field}» — поля здесь: {has}" :de "kein Feld «{field}» — Felder hier: {has}" :en "no field «{field}» — fields here: {has}"}
   :q/filter-no-field-bare {:ru "нет поля «{field}» (значение пишется в кавычках: \"{field}\")" :de "kein Feld «{field}» (ein Wert steht in Anführungszeichen: \"{field}\")" :en "no field «{field}» (a value is quoted: \"{field}\")"}
   :q/filter-no-field-has-bare {:ru "нет поля «{field}» — поля здесь: {has} (значение пишется в кавычках: \"{field}\")" :de "kein Feld «{field}» — Felder hier: {has} (ein Wert steht in Anführungszeichen: \"{field}\")" :en "no field «{field}» — fields here: {has} (a value is quoted: \"{field}\")"}
   :q/filter-cannot-read {:ru "не получается читать дальше «{at}» — фильтр — это условие: поле = \"значение\", через AND / OR" :de "ab «{at}» nicht lesbar — ein Filter ist eine Bedingung: Feld = \"Wert\", verbunden mit AND / OR" :en "cannot read on from «{at}» — a filter is a condition: field = \"value\", joined by AND / OR"}
   :q/table-alone {:ru "таблица (подсчёты, поля) отвечает одна: её не соединяют с другими частями через UNION, EXCEPT или INTERSECT" :de "eine Tabelle (Zählungen, Felder) antwortet allein: sie wird mit keinem anderen Teil durch UNION, EXCEPT oder INTERSECT verbunden" :en "a table (counts, fields) answers alone: it is joined to no other part by UNION, EXCEPT or INTERSECT"}
   :q/did-you-mean {:ru "может быть, «{name}»?" :de "vielleicht «{name}»?" :en "did you mean «{name}»?"}
   :q/no-field {:ru "у «{var}» нет поля «{field}»" :de "«{var}» hat kein Feld «{field}»" :en "«{var}» has no field «{field}»"}
   :q/no-field-has {:ru "у «{var}» нет поля «{field}» — есть: {has}" :de "«{var}» hat kein Feld «{field}» — vorhanden: {has}" :en "«{var}» has no field «{field}» — it has: {has}"}
   :q/no-field-bare {:ru "у «{var}» нет поля «{field}» (значение пишется в кавычках: \"{field}\")" :de "«{var}» hat kein Feld «{field}» (ein Wert steht in Anführungszeichen: \"{field}\")" :en "«{var}» has no field «{field}» (a value is quoted: \"{field}\")"}
   :q/no-field-has-bare {:ru "у «{var}» нет поля «{field}» — есть: {has} (значение пишется в кавычках: \"{field}\")" :de "«{var}» hat kein Feld «{field}» — vorhanden: {has} (ein Wert steht in Anführungszeichen: \"{field}\")" :en "«{var}» has no field «{field}» — it has: {has} (a value is quoted: \"{field}\")"}
   :q/link-no-field {:ru "у связи нет поля «{field}»" :de "die Verbindung hat kein Feld «{field}»" :en "the link has no field «{field}»"}
   :q/link-no-field-has {:ru "у связи нет поля «{field}» — есть: {has}" :de "die Verbindung hat kein Feld «{field}» — vorhanden: {has}" :en "the link has no field «{field}» — it has: {has}"}
   :q/field-text {:ru "«{field}» — текст, а не {value}" :de "«{field}» ist Text, nicht {value}" :en "«{field}» is text, not {value}"}
   :q/field-number {:ru "«{field}» — число, а не {value}" :de "«{field}» ist eine Zahl, nicht {value}" :en "«{field}» is number, not {value}"}
   :q/field-yes-no {:ru "«{field}» — да или нет, а не {value}" :de "«{field}» ist ja oder nein, nicht {value}" :en "«{field}» is yes-no, not {value}"}
   :q/not-text {:ru "«{field}» — не текст: LIKE, STARTS WITH, ENDS WITH и CONTAINS читают текст" :de "«{field}» ist kein Text: LIKE, STARTS WITH, ENDS WITH und CONTAINS lesen Text" :en "«{field}» is not text: LIKE, STARTS WITH, ENDS WITH and CONTAINS read text"}
   :q/not-a-list {:ru "«{field}» — не список: «'x' IN {field}» спрашивает о списке; одно значение сравнивают через =" :de "«{field}» ist keine Liste: «'x' IN {field}» fragt nach einer Liste; ein einzelner Wert wird mit = verglichen" :en "«{field}» is not a list: «'x' IN {field}» asks a list; a single value is compared with ="}
   :q/is-a-list {:ru "«{field}» — список: есть ли в нём значение, спрашивает «'x' IN {field}»" :de "«{field}» ist eine Liste: ob sie einen Wert enthält, fragt «'x' IN {field}»" :en "«{field}» is a list: «'x' IN {field}» asks whether it holds a value"}
   :q/duration-months {:ru "{value}: месяцы и годы разной длины — длительность считают в неделях, днях, часах, минутах, секундах: P30D" :de "{value}: Monate und Jahre sind verschieden lang — eine Dauer zählt Wochen, Tage, Stunden, Minuten, Sekunden: P30D" :en "{value}: months and years differ in length — a duration counts weeks, days, hours, minutes, seconds: P30D"}
   :q/bad-duration {:ru "{value} — не длительность: P2D, PT12H, P1W, P1DT12H" :de "{value} ist keine Dauer: P2D, PT12H, P1W, P1DT12H" :en "{value} is no duration: P2D, PT12H, P1W, P1DT12H"}
   :q/bad-date {:ru "{value} — не дата: date(\"2026-12-01\")" :de "{value} ist kein Datum: date(\"2026-12-01\")" :en "{value} is no date: date(\"2026-12-01\")"}
   :q/bad-datetime {:ru "{value} — не дата и время: datetime(\"2026-12-01T10:00:00Z\")" :de "{value} ist kein Datum mit Uhrzeit: datetime(\"2026-12-01T10:00:00Z\")" :en "{value} is no date and time: datetime(\"2026-12-01T10:00:00Z\")"}
   :q/time-not-field {:ru "now(), date(…) и datetime(…) сравнивают с полем даты и времени: r.started < now() - duration(\"P2D\")" :de "now(), date(…) und datetime(…) werden mit einem Datums-Zeit-Feld verglichen: r.started < now() - duration(\"P2D\")" :en "now(), date(…) and datetime(…) are compared with a date-time field: r.started < now() - duration(\"P2D\")"}
   :q/not-date-time {:ru "«{field}» — не дата и время: now(), date(…) и datetime(…) сравнивают с полем даты и времени" :de "«{field}» ist kein Datum mit Uhrzeit: now(), date(…) und datetime(…) werden mit einem Datums-Zeit-Feld verglichen" :en "«{field}» is not a date-time: now(), date(…) and datetime(…) are compared with a date-time field"}
   :q/field-no-order {:ru "«{field}» — да или нет: порядка у него нет" :de "«{field}» ist ja oder nein: es hat keine Reihenfolge" :en "«{field}» is yes or no: it has no order"}
   :q/not-in-enum {:ru "«{field}» — одно из: {enum}; не {value}" :de "«{field}» ist eines von {enum} — nicht {value}" :en "«{field}» is one of {enum} — not {value}"}
   :q/unjoined {:ru "каждый шаблон должен делить узел с предыдущими (с ними ничто не связывает «{vars}»)" :de "jedes Muster muss einen Knoten mit den vorherigen teilen (nichts verbindet «{vars}» mit ihnen)" :en "every pattern must share a node with the ones before it (nothing joins «{vars}» to them)"}
   :q/exists-outer-typed {:ru "внутри EXISTS «{var}» — узел снаружи: его тип и поля задают в его MATCH" :de "in EXISTS ist «{var}» der Knoten von außen: Typ und Felder stehen in seinem MATCH" :en "inside EXISTS, «{var}» is the node from outside: give its type and fields in its MATCH"}
   :q/no-type {:ru "в онтологии нет типа «{type}» — есть: {has}" :de "die Ontologie hat keinen Typ «{type}» — vorhanden: {has}" :en "no type «{type}» in the ontology — it has: {has}"}
   :q/no-type-here {:ru "в онтологии нет типа «{type}»" :de "die Ontologie hat keinen Typ «{type}»" :en "no type «{type}» in the ontology"}
   :q/types-clash {:ru "у «{var}» указаны типы, которые не могут выполняться вместе" :de "«{var}» hat Typen, die nicht beide gelten können" :en "«{var}» is given types that cannot both hold"}
   :q/no-relation {:ru "в онтологии нет связи «{rel}» — есть: {has}" :de "die Ontologie hat keine Beziehung «{rel}» — vorhanden: {has}" :en "no relation «{rel}» in the ontology — it has: {has}"}
   :q/range-min {:ru "диапазон связи начинается хотя бы с 1: *1..3" :de "der Bereich einer Verbindung beginnt bei mindestens 1: *1..3" :en "a link's range starts at 1 at least: *1..3"}
   :q/range-max {:ru "связь достаёт не дальше чем на {max} шагов: *1..{max}" :de "eine Verbindung reicht höchstens {max} Schritte weit: *1..{max}" :en "a link reaches at most {max} steps: *1..{max}"}
   :q/range-empty {:ru "диапазон от {min} до {max} пуст" :de "ein Bereich von {min} bis {max} ist leer" :en "a range from {min} to {max} is empty"}
   :q/range-props {:ru "связь в несколько шагов не принимает {field: value}" :de "eine Verbindung über mehrere Schritte nimmt kein {field: value}" :en "a link of several steps takes no {field: value}"}
   :q/link-steps {:ru "«{var}» — связь в несколько шагов: полей у неё нет" :de "«{var}» ist eine Verbindung über mehrere Schritte: sie hat keine Felder" :en "«{var}» is a link of several steps: it has no fields"}
   :q/link-no-builtin {:ru "у связи нет {field}: «{var}.{field}»" :de "eine Verbindung hat kein {field}: «{var}.{field}»" :en "a link has no {field}: «{var}.{field}»"}
   :q/not-in-match {:ru "«{var}» нет ни в одном MATCH" :de "«{var}» steht in keinem MATCH" :en "«{var}» is not in any MATCH"}
   :q/whose-field {:ru "«{field}»: скажите, чьё это поле — v.{field}" :de "«{field}»: sagen Sie, wessen Feld es ist — v.{field}" :en "«{field}»: say whose field it is — v.{field}"}
   :q/type-by-name {:ru "type сравнивают с именем типа: type = Service" :de "type wird mit dem Namen eines Typs verglichen: type = Service" :en "type is compared with a type's name: type = Service"}
   :q/type-ops {:ru "type сравнивают через =, <> или IN" :de "type wird mit =, <> oder IN verglichen" :en "type is compared with =, <> or IN"}
   :q/type-in-names {:ru "IN для type перечисляет имена типов" :de "IN zählt für type Namen von Typen auf" :en "IN lists types' names for type"}
   :q/quote-in-list {:ru "«{word}» в списке: значение пишется в кавычках, \"{word}\"" :de "«{word}» in einer Liste: ein Wert steht in Anführungszeichen, \"{word}\"" :en "«{word}» in a list: a value is quoted, \"{word}\""}
   :q/type-null {:ru "у каждого узла есть тип: type IS NULL не выполняется никогда" :de "jeder Knoten hat einen Typ: type IS NULL gilt nie" :en "every node has a type: type IS NULL never holds"}
   :q/yes-no-order {:ru "у «да / нет» нет порядка" :de "ja / nein hat keine Reihenfolge" :en "yes / no has no order"}
   :q/in-list-field {:ru "IN после значения называет поле-список: 'x' IN n.tags" :de "IN nach einem Wert nennt ein Listenfeld: 'x' IN n.tags" :en "IN after a value names a list field: 'x' IN n.tags"}
   :q/exists-start {:ru "EXISTS { … } начинается с узла снаружи: EXISTS { (s)-[:reads]->() }" :de "EXISTS { … } beginnt bei einem Knoten von außen: EXISTS { (s)-[:reads]->() }" :en "EXISTS { … } starts from a node outside it: EXISTS { (s)-[:reads]->() }"}
   :q/exists-one-step {:ru "внутри EXISTS связь — это один шаг: без *диапазона" :de "in EXISTS ist eine Verbindung ein Schritt: kein *Bereich" :en "inside EXISTS a link is one step: no *range"}
   :q/no-procedure {:ru "нет процедуры «{proc}» — есть CALL {procs}" :de "keine Prozedur «{proc}» — es gibt CALL {procs}" :en "no procedure «{proc}» — CALL {procs}"}
   :q/call-arity {:ru "{proc}(…) принимает от {need} до {most} аргументов" :de "{proc}(…) nimmt {need} bis {most} Argumente" :en "{proc}(…) takes {takes}"}
   :q/call-arg-text {:ru "{proc}(…): аргумент {n} — текст, а не {value}" :de "{proc}(…): Argument {n} ist Text, nicht {value}" :en "{proc}(…): {what} is text, not {value}"}
   :q/call-arg-number {:ru "{proc}(…): аргумент {n} — число, а не {value}" :de "{proc}(…): Argument {n} ist eine Zahl, nicht {value}" :en "{proc}(…): {what} is number, not {value}"}
   :q/call-arg-yes-no {:ru "{proc}(…): аргумент {n} — да или нет, а не {value}" :de "{proc}(…): Argument {n} ist ja oder nein, nicht {value}" :en "{proc}(…): {what} is yes-no, not {value}"}
   :q/yield-used {:ru "YIELD вводит новое имя: «{var}» уже занято" :de "YIELD vergibt einen neuen Namen: «{var}» ist schon vergeben" :en "YIELD a new name: «{var}» is already used"}
   :q/link-in-table {:ru "«{var}» — связь или путь: в таблице возвращают их узлы или поля" :de "«{var}» ist eine Verbindung oder ein Pfad: eine Tabelle gibt ihre Knoten oder Felder zurück" :en "«{var}» is a link or a path: in a table, return its nodes or its fields"}
   :q/labels-node {:ru "labels(…) принимает узел: «{var}» — не узел" :de "labels(…) nimmt einen Knoten: «{var}» ist keiner" :en "labels(…) takes a node: «{var}» is not one"}
   :q/count-link {:ru "«{var}» — связь или путь: count(*) считает строки" :de "«{var}» ist eine Verbindung oder ein Pfad: count(*) zählt die Zeilen" :en "«{var}» is a link or a path: count(*) counts the rows"}
   :q/agg-field {:ru "{agg}(…) принимает поле: {agg}(n.price)" :de "{agg}(…) nimmt ein Feld: {agg}(n.price)" :en "{agg}(…) takes a field: {agg}(n.price)"}
   :q/agg-number {:ru "{agg}(…) складывает числа: «{field}» — не число" :de "{agg}(…) addiert Zahlen: «{field}» ist keine Zahl" :en "{agg}(…) adds numbers: «{field}» is not a number"}
   :q/order-link {:ru "ORDER BY «{var}»: у связи или пути нет порядка — упорядочите по полю" :de "ORDER BY «{var}»: eine Verbindung oder ein Pfad hat keine Reihenfolge — nach einem Feld ordnen" :en "ORDER BY «{var}»: a link or a path has no order — order by a field"}
   :q/second-call {:ru "«{var}» получен из второго CALL: соедините его с остальными шаблоном, MATCH (a)-[…]-({var})" :de "«{var}» kommt aus einem zweiten CALL: verbinden Sie ihn mit den anderen durch ein Muster, MATCH (a)-[…]-({var})" :en "«{var}» comes from a second CALL: join it to the others by a pattern, MATCH (a)-[…]-({var})"}
   :q/field-quote {:ru "в имени поля не может быть двойной кавычки: {field}" :de "ein Feldname darf kein doppeltes Anführungszeichen enthalten: {field}" :en "a field name cannot hold a double quote: {field}"}
   :q/return-nothing {:ru "RETURN не называет ничего, что показать" :de "RETURN nennt nichts, was gezeigt werden soll" :en "RETURN names nothing to show"}
   :q/limit-max {:ru "LIMIT — не больше {max}" :de "LIMIT höchstens {max}" :en "LIMIT at most {max}"}
   :q/order-count {:ru "ORDER BY по количеству требует этого количества в RETURN" :de "ORDER BY nach einer Anzahl braucht die Anzahl in RETURN" :en "ORDER BY a count needs the count in RETURN"}})
