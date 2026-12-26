(ns loretile.i18n-chat
  "Intake chat strings (:chat/…). Every entry carries ru, de AND en — test/i18n-check.js fails otherwise. LLM PROMPTS are not here: they stay in chat.cljs, the model reads them, not the user.")

(def strings
  {;; documents into an ontology graph (wiki/Ontology-Graph.md slice 3)
   :chat/accept-all-types {:ru "Принять все типы ({n})" :de "Alle Typen annehmen ({n})" :en "Accept all types ({n})"}
   :chat/accept-all-relations {:ru "Принять все связи ({n})" :de "Alle Beziehungen annehmen ({n})" :en "Accept all relations ({n})"}
   :chat/derive-tag {:ru "дальше" :de "weiter" :en "next"}
   :chat/derive-lead {:ru "Когда виды вещей и связи онтологии разобраны — заполнить «{graph}» из «{doc}»: сами вещи и связи между ними." :de "Wenn die Arten von Dingen und Verbindungen der Ontologie entschieden sind — „{graph}“ aus „{doc}“ füllen: die Dinge selbst und ihre Verbindungen." :en "Once the ontology's kinds of things and links are decided — fill «{graph}» from \"{doc}\": the things themselves and how they connect."}
   :chat/derive-wait {:ru "Ещё не разобрано карточек: {n}." :de "Noch {n} {n|Karte|Karten} offen." :en "{n} {n|card|cards} still open."}
   :chat/derive-go {:ru "Теперь заполнить «{graph}» из этого документа" :de "Jetzt „{graph}“ aus diesem Dokument füllen" :en "Now fill «{graph}» from this document"}
   :chat/type-draft-tag {:ru "нет такого типа" :de "Typ fehlt" :en "missing type"}
   :chat/type-draft-q {:ru "Документ называет вид «{type}», которого нет в онтологии «{onto}». Добавить?" :de "Das Dokument nennt die Art „{type}“, die in der Ontologie „{onto}“ fehlt. Hinzufügen?" :en "The document names a kind «{type}» the ontology «{onto}» lacks. Add it?"}
   :chat/type-draft-not-type {:ru "Ничего не добавлено: «{title}» уже есть в онтологии, но это не тип, и узлов такого типа быть не может." :de "Nichts hinzugefügt: „{title}“ steht schon in der Ontologie, ist dort aber kein Typ — Knoten dieses Typs kann es nicht geben." :en "Nothing was added: “{title}” is already in the ontology, but it is not a type, so no node can be of it."}
   :chat/type-draft-examples {:ru "например: {list}" :de "z. B.: {list}" :en "e.g.: {list}"}
   :chat/type-draft-waiting {:ru "Ждут этого типа: {n}" :de "Warten auf diesen Typ: {n}" :en "Waiting for this type: {n}"}
   :chat/type-draft-add {:ru "Добавить в онтологию" :de "Zur Ontologie hinzufügen" :en "Add to the ontology"}
   :chat/relation-draft-tag {:ru "нет такой связи" :de "Beziehung fehlt" :en "missing relation"}
   :chat/relation-draft-q {:ru "Документ называет связь «{rel}», которой нет в онтологии «{onto}». Добавить?" :de "Das Dokument nennt die Verknüpfung „{rel}“, die in der Ontologie „{onto}“ fehlt. Hinzufügen?" :en "The document names a link «{rel}» the ontology «{onto}» lacks. Add it?"}
   :chat/relation-draft-waiting {:ru "Ждут этой связи: {n}" :de "Warten auf diese Beziehung: {n}" :en "Waiting for this relation: {n}"}
   :chat/triage-tag {:ru "новый документ" :de "neues Dokument" :en "new document"}
   :chat/triage-q {:ru "Что сделать с «{name}»?" :de "Was soll mit „{name}“ geschehen?" :en "What should I do with \"{name}\"?"}
   :chat/triage-extract {:ru "Извлечь из него онтологию" :de "Eine Ontologie daraus gewinnen" :en "Extract an ontology from it"}
   :chat/triage-extract-hint {:ru "Какие бывают вещи и как они связаны — в новую онтологию «{model}». Потом этим же документом можно заполнить граф по ней." :de "Welche Dinge es gibt und wie sie zusammenhängen — in eine neue Ontologie „{model}“. Danach kann dasselbe Dokument einen Graphen danach füllen." :en "What kinds of things there are and how they connect — into a new ontology «{model}». Then the same document can fill a graph on it."}
   :chat/triage-content {:ru "Добавить его содержимое в этот граф" :de "Seinen Inhalt in diesen Graphen aufnehmen" :en "Add its content to this graph"}
   :chat/triage-content-hint {:ru "Вещи, которые он называет, и связи между ними — карточками для «{graph}»." :de "Die Dinge, die es nennt, und ihre Verbindungen — als Karten für „{graph}“." :en "The things it names and how they connect — as cards for «{graph}»."}
   :chat/card-refused {:ru "Не принято — исправьте причину и примите снова." :de "Nicht übernommen — beheben Sie den Grund und übernehmen Sie erneut." :en "Not accepted — fix the cause and accept again."}
   :chat/triage-into-model {:ru "Добавить его типы в эту онтологию" :de "Seine Typen in diese Ontologie aufnehmen" :en "Add its types to this ontology"}
   :chat/triage-into-model-hint {:ru "Типы и связи из документа — карточками в онтологию «{model}»." :de "Typen und Verknüpfungen aus dem Dokument — als Karten in die Ontologie „{model}“." :en "The document's types and links — as cards for the ontology «{model}»."}
   :chat/triage-types {:ru "Добавить его типы в онтологию этого графа" :de "Seine Typen in die Ontologie dieses Graphen aufnehmen" :en "Add its types to this graph's ontology"}
   :chat/triage-types-hint {:ru "Новые виды вещей и связей — карточками в онтологию «{model}»; «{graph}» пойдёт за ней." :de "Neue Arten von Dingen und Verbindungen — als Karten in die Ontologie „{model}“; „{graph}“ folgt ihr." :en "New kinds of things and links — as cards for the ontology «{model}»; «{graph}» follows it."}
   :chat/derive-new-lead {:ru "Когда виды вещей и связи онтологии разобраны — граф «{graph}» по ней из «{doc}»: сами вещи и связи между ними." :de "Wenn die Arten von Dingen und Verbindungen der Ontologie entschieden sind — ein Graph „{graph}“ danach aus „{doc}“: die Dinge selbst und ihre Verbindungen." :en "Once the ontology's kinds of things and links are decided — a graph «{graph}» on it from \"{doc}\": the things themselves and how they connect."}
   :chat/derive-new-go {:ru "Теперь сделать граф «{graph}» из этого документа" :de "Jetzt den Graphen „{graph}“ aus diesem Dokument machen" :en "Now make the graph «{graph}» from this document"}
   :chat/no-graph-text {:ru "Граф не открыт. Приложите документ — извлеку из него онтологию, или наберите {cmd} <название>, чтобы создать онтологию." :de "Kein Graph ist geöffnet. Hängen Sie ein Dokument an — ich gewinne eine Ontologie daraus — oder tippen Sie {cmd} <Titel>, um eine Ontologie anzulegen." :en "No graph is open. Attach a document and I will extract an ontology from it, or type {cmd} <title> to make an ontology."}
   :chat/model-check-wait {:ru "Проверю онтологию, когда карточки разобраны (осталось: {n})." :de "Ich prüfe die Ontologie, wenn die Karten entschieden sind (offen: {n})." :en "I will check the ontology once the cards are decided ({n} left)."}
   :chat/model-check-problems {:ru "Онтология пока не считается — проблем: {n}. Что исправить:" :de "Die Ontologie geht noch nicht auf — Probleme: {n}. Was zu beheben ist:" :en "The ontology does not calculate yet — {n} {n|problem|problems}. What to fix:"}
   :chat/model-check-untyped {:ru "Типов: {n}; полей у них ещё нет — узел такого типа примет любые свойства. Объявите поля у типа или интерфейс — поля, общие для нескольких типов, — чтобы каждая запись проверялась." :de "Typen: {n}; noch ohne Felder — ein Knoten nimmt beliebige Eigenschaften. Deklarieren Sie Felder am Typ oder eine Schnittstelle — Felder, die mehrere Typen teilen —, damit jeder Eintrag geprüft wird." :en "{n} {n|type|types}, no fields yet — a node of {n|it|them} takes any properties. Declare fields on a type, or an interface — fields several types share — to have every write checked."}
   :chat/model-check-ok {:ru "Онтология считается: типов {n}, интерфейсов {i}, форматов значений {v}. Каждая запись по ней проверяется." :de "Die Ontologie geht auf: {n} {n|Typ|Typen}, {i} {i|Schnittstelle|Schnittstellen}, {v} {v|Werteformat|Werteformate}. Jeder Eintrag danach wird geprüft." :en "The ontology calculates: {n} {n|type|types}, {i} {i|interface|interfaces}, {v} value {v|format|formats}. Every write on it is checked."}
   :chat/model-check-open {:ru "Открыть «{graph}»" :de "„{graph}“ öffnen" :en "Open «{graph}»"}
   :chat/model-check-done {:ru "Готово" :de "Fertig" :en "Done"}
   :chat/cmd-ontology {:ru "Создать онтологию и спроектировать её с ассистентом" :de "Eine Ontologie anlegen und mit dem Assistenten entwerfen" :en "Make an ontology and design it with the assistant"}
   :chat/action-create-model {:ru "Создать онтологию «{title}»" :de "Ontologie „{title}“ anlegen" :en "Create the ontology “{title}”"}
   :chat/action-create-model-data {:ru "Создать онтологию «{title}» и граф данных по ней" :de "Ontologie „{title}“ und einen Datengraphen danach anlegen" :en "Create the ontology “{title}” and a data graph on it"}
   :chat/triage-model {:ru "Свою онтологию из этого документа" :de "Ihre eigene Ontologie aus diesem Dokument" :en "Your own ontology from this document"}
   :chat/triage-model-hint {:ru "Какие бывают вещи и как они связаны — прочитаю в онтологию «{model}». Потом этим же документом заполним «{graph}»." :de "Welche Dinge es gibt und wie sie zusammenhängen — in die Ontologie „{model}“ gelesen. Danach füllt dasselbe Dokument „{graph}“." :en "What kinds of things there are and how they connect — read into the ontology «{model}». Then the same document fills «{graph}»."}
   :chat/triage-go {:ru "Продолжить" :de "Weiter" :en "Continue"}
   :chat/auto-accept {:ru "Принять всё, что предложит" :de "Alles annehmen, was es vorschlägt" :en "Accept everything it proposes"}
   :chat/auto-accept-hint {:ru " — по одному, по правилам графа; отклонённое останется карточкой, всё принятое — непросмотренным"
                           :de " — einzeln, nach den Regeln des Graphen; Abgelehntes bleibt als Karte, alles Angenommene ungeprüft"
                           :en " — one by one, by the graph's rules; what is refused stays a card, everything accepted stays unreviewed"}
   :chat/auto-tally {:ru "Принято {n}, осталось {m}." :de "Angenommen {n}, offen {m}." :en "Accepted {n}, left {m}."}
   :chat/auto-tally-stale {:ru "Из них {k} {k|изменилось|изменились|изменились} с тех пор, как {k|было предложено|были предложены|были предложены}, — посмотрите ещё раз." :de "Davon {k|hat|haben} sich {k} geändert, seit {k|es vorgeschlagen wurde|sie vorgeschlagen wurden} — bitte noch einmal ansehen." :en "{k} of them changed since {k|it was|they were} proposed — review {k|it|them} again."}
   :chat/stale-card {:ru "Это изменилось с тех пор, как было предложено, — посмотрите ещё раз." :de "Das hat sich geändert, seit es vorgeschlagen wurde — bitte noch einmal prüfen." :en "This changed since it was proposed — review again."}
   :chat/stale-apply {:ru "Всё равно применить к текущей версии" :de "Trotzdem auf die aktuelle Version anwenden" :en "Apply anyway to the current version"}
   :chat/triage-perspective-q {:ru "Что должна описывать онтология?" :de "Was soll die Ontologie beschreiben?" :en "What should the ontology describe?"}
   :chat/perspective-data {:ru "То, о чём говорит документ (его данные)" :de "Die Dinge im Dokument (seine Daten)" :en "The things in the document (its data)"}
   :chat/perspective-business {:ru "Как работает бизнес — процессы, роли, системы, бизнес-объекты" :de "Wie das Geschäft funktioniert — Prozesse, Rollen, Systeme, Geschäftsobjekte" :en "How the business works — processes, roles, systems, business objects"}
   :chat/perspective-own {:ru "Своими словами…" :de "In eigenen Worten…" :en "In my own words…"}
   :chat/perspective-own-ph {:ru "например: кто согласует закупки и в какой системе" :de "z. B.: wer Einkäufe freigibt und in welchem System" :en "e.g. who approves purchases and in which system"}
   :chat/triage-how-much {:ru "Сколько прочитать?" :de "Wie viel lesen?" :en "How much to read?"}
   :chat/type-tag {:ru "тип" :de "Typ" :en "type"}
   :chat/relation-tag {:ru "связь онтологии" :de "Verknüpfung der Ontologie" :en "ontology link"}
   :chat/vocab-exists {:ru "Уже есть в онтологии: название и описание останутся как есть, добавится только недостающее." :de "Gibt es schon in der Ontologie: Name und Beschreibung bleiben, nur Fehlendes kommt hinzu." :en "Already in the ontology: its name and description stay, only what it lacks is added."}
   :chat/vocab-nothing-lacks {:ru "Уже есть в онтологии: добавлять нечего." :de "Gibt es schon in der Ontologie: Es gibt nichts hinzuzufügen." :en "Already in the ontology: there is nothing to add."}
   :chat/vocab-nothing {:ru "Ничего не добавлено, уже есть в онтологии: {names}." :de "Nichts hinzugefügt, schon in der Ontologie: {names}." :en "Nothing was added, already in the ontology: {names}."}
   :chat/vocab-not-interface {:ru "Связи «{title}» с «{names}» не будет: в этой онтологии это не интерфейс." :de "Keine Verbindung von „{title}“ zu „{names}“: Das ist in dieser Ontologie keine Schnittstelle." :en "No link from “{title}” to “{names}”: in this ontology that is not an interface."}
   :chat/ttl-imports {:ru "Файл подключает другие онтологии (owl:imports) — их он не приносит: {list}. Опубликованную версию онтологии включают на странице онтологии." :de "Die Datei bindet andere Ontologien ein (owl:imports) — sie bringt sie nicht mit: {list}. Eine veröffentlichte Version bindet man auf der Ontologie-Seite ein." :en "The file imports other ontologies (owl:imports) — it does not bring them: {list}. A published version is included on the ontology page."}
   :chat/vocab-proposed {:ru "Предложено типов: {t}, связей: {r}. Примите нужные — связь приводит свои типы с собой." :de "Vorgeschlagen: {t} {t|Typ|Typen}, {r} {r|Beziehung|Beziehungen}. Nehmen Sie an, was passt — eine Beziehung bringt ihre Typen mit." :en "Proposed: {t} {t|type|types}, {r} {r|relation|relations}. Accept what fits — a relation brings its types along."}
   :chat/interface-tag {:ru "интерфейс" :de "Schnittstelle" :en "interface"}
   :chat/value-type-tag {:ru "формат значения" :de "Werteformat" :en "value format"}
   :chat/vocab-fields {:ru "Поля: {fields}" :de "Felder: {fields}" :en "Fields: {fields}"}
   :chat/vocab-implements {:ru "Реализует: {names}" :de "Implementiert: {names}" :en "Implements: {names}"}
   :chat/vocab-extends {:ru "Расширяет: {names}" :de "Erweitert: {names}" :en "Extends: {names}"}
   :chat/vocab-fields-kept {:ru "Объявленные поля сохранятся — добавятся только новые." :de "Deklarierte Felder bleiben — nur neue kommen hinzu." :en "Declared fields stay — only new ones are added."}
   :chat/vocab-brings {:ru "Примет с собой: {names}" :de "Nimmt mit: {names}" :en "Brings along: {names}"}
   :chat/vocab-brings-unsure {:ru "среди них то, в чём ИИ не уверен, — сама собой не примется" :de "darunter etwas, bei dem die KI unsicher ist — wird nicht von selbst angenommen" :en "among them one the AI is unsure about, so it is not accepted by itself"}
   :chat/vocab-bare-ends {:ru "Не объявлено: {names} — сначала добавьте этот тип в онтологию" :de "Nicht deklariert: {names} — fügen Sie diesen Typ zuerst der Ontologie hinzu" :en "Not declared: {names}. Add this type to the ontology first"}
   :chat/vocab-file-elsewhere {:ru "Это файл онтологии — откройте граф онтологии (или создайте его) и отдайте файл туда." :de "Das ist eine Ontologie-Datei — öffnen Sie einen Ontologie-Graphen (oder legen Sie einen an) und geben Sie die Datei dort ab." :en "This is an ontology file — open an ontology graph (or make one) and drop the file there."}
   :chat/doc-read {:ru "Прикреплён «{name}»: " :de "„{name}“ angehängt: " :en "Attached \"{name}\": "}
   :chat/doc-pages {:ru "{n} стр., " :de "{n} S., " :en "{n} pp., "}
   :chat/doc-chars {:ru "{n} {n|знак|знака|знаков}" :de "{n} Zeichen" :en "{n} {n|character|characters}"}
   :chat/doc-truncated {:ru "; ИИ-модель прочтёт только первые {n}" :de "; das KI-Modell liest nur die ersten {n}" :en "; the AI model reads only the first {n}"}
   :chat/doc-size {:ru "{chars} знаков · частей: {parts} · около {tokens} единиц текста из дневного лимита ассистента"
                   :de "{chars} Zeichen · {parts} {parts|Teil|Teile} · etwa {tokens} Texteinheiten des Tageslimits des Assistenten"
                   :en "{chars} characters · {parts} {parts|part|parts} · about {tokens} units of text of the assistant's daily limit"}
   :chat/doc-left {:ru " (осталось {left})" :de " (übrig: {left})" :en " ({left} left)"}
   :chat/doc-over-budget {:ru " — больше, чем осталось на сегодня ({left})" :de " — mehr, als heute übrig ist ({left})" :en " — more than is left today ({left})"}
   :chat/extent-all {:ru "Прочитать всё" :de "Alles lesen" :en "Read all"}
   :chat/extent-first {:ru "Только первые {n} знаков" :de "Nur die ersten {n} Zeichen" :en "Only the first {n} characters"}
   :chat/extent-pages {:ru "Страницы" :de "Seiten" :en "Pages"}
   :chat/extent-from {:ru "со страницы" :de "ab Seite" :en "from page"}
   :chat/extent-to {:ru "по страницу" :de "bis Seite" :en "to page"}
   :chat/busy-reading {:ru "Ещё читаю «{name}» — часть {i} из {n}. Остановите чтение, чтобы отправить другое."
                       :de "Lese noch „{name}“ — Teil {i} von {n}. Stoppen Sie das Lesen, um etwas anderes zu senden."
                       :en "Still reading «{name}» — part {i} of {n}. Stop it to send something else."}
   :chat/file-read-error {:ru "Не смог прочитать файл: "
                           :de "Datei konnte nicht gelesen werden: "
                           :en "Could not read the file: "}
   :chat/course-targets-note {:ru "Цели предложены." :de "Ziele vorgeschlagen." :en "Targets proposed."}
   :chat/unmatched-prefix {:ru "Нет в базе: " :de "Nicht in der Basis: " :en "Not in the base: "}
   :chat/unmatched-suffix {:ru " — это работа для интейк-чата."
                            :de " — das ist Arbeit für den Assistenten."
                            :en " — that's a job for the intake chat."}
   :chat/error-prefix {:ru "Ошибка: " :de "Fehler: " :en "Error: "}
   :chat/finding-targets {:ru "…подбираю темы…" :de "…suche passende Themen…" :en "…finding topics…"}
   :chat/target-tag {:ru "цель" :de "Ziel" :en "target"}
   :chat/add-to-course {:ru "В курс" :de "In den Kurs" :en "Add to course"}
   :chat/no {:ru "Нет" :de "Nein" :en "No"}
   :chat/course-goal-placeholder {:ru "Опишите курс: для кого, о чём, сколько времени…"
                                   :de "Beschreiben Sie den Kurs: für wen, worüber, wie viel Zeit…"
                                   :en "Describe the course: for whom, about what, how much time…"}
   :chat/pick-targets {:ru "Подобрать цели" :de "Ziele vorschlagen" :en "Suggest targets"}
   :chat/file-tag {:ru "файл: " :de "Datei: " :en "file: "}
   :chat/nothing-proposed {:ru "Предложений нет." :de "Keine Vorschläge." :en "Nothing proposed."}
   :chat/proposals-note {:ru "Предложения готовы." :de "Vorschläge sind fertig." :en "Proposals are ready."}
   ;; plain words: what happened and that nothing needs doing (issue #11)
   :chat/dropped {:ru "Не предложено повторно: {n} — это уже есть в графе или вы отклонили это раньше. Делать ничего не нужно."
                  :de "Nicht erneut vorgeschlagen: {n} — schon im Graphen oder früher von Ihnen verworfen. Sie müssen nichts tun."
                  :en "Not proposed again: {n} — already in the graph, or you discarded them before. Nothing to do."}
   ;; a read-only example (a demo's original): nothing written, nothing lost (issues #5, #18)
   :chat/action-asks {:ru "Выше остались вопросы. Ответьте на них, чтобы уточнить, — или постройте онтологию сейчас из того, что уже сказано." :de "Oben stehen noch Fragen. Beantworten Sie sie, um mehr zu klären — oder bauen Sie die Ontologie jetzt aus dem bisher Gesagten." :en "There are questions above. Answer them to clarify more — or build the ontology now from what you have given."}
   :chat/action-clarify {:ru "Уточнить ещё" :de "Weiter klären" :en "Clarify more"}
   :chat/action-build-now {:ru "Построить из сказанного" :de "Aus dem Gesagten bauen" :en "Build from what you've given"}
   :chat/read-only-tag {:ru "Пример только для чтения" :de "Beispiel, nur zum Lesen" :en "Read-only example"}
   :chat/read-only-lead {:ru "Это общий пример, в нём ничего не сохраняется. Дублируйте его — и продолжайте в своей копии: то, что вы спросили или приняли, будет сделано там. Или начните свой граф — ваш текст останется в поле ввода."
                         :de "Dies ist ein gemeinsames Beispiel, darin wird nichts gespeichert. Duplizieren Sie es und machen Sie in Ihrer Kopie weiter: Was Sie gefragt oder übernommen haben, geschieht dort. Oder beginnen Sie einen eigenen Graphen — Ihr Text bleibt im Eingabefeld."
                         :en "This is a shared example, so nothing is saved in it. Duplicate it and carry on in your own copy: what you asked or accepted is done there. Or start a graph of your own — your text stays in the message field."}
   :chat/read-only-viewer {:ru "Этот граф вам доступен только для чтения, здесь ничего не сохраняется." :de "Diesen Graphen können Sie nur lesen, hier wird nichts gespeichert." :en "You can only read this graph, so nothing is saved here."}
   :chat/read-only-duplicate {:ru "Дублировать и продолжить" :de "Duplizieren und weitermachen" :en "Duplicate and continue"}
   :chat/read-only-new {:ru "Начать новый граф" :de "Neuen Graphen beginnen" :en "Start a new graph"}
   :chat/read-only-copied {:ru "Открыта ваша копия «{title}» — продолжаю в ней." :de "Ihre Kopie „{title}“ ist offen — ich mache dort weiter." :en "Your copy “{title}” is open — carrying on there."}
   :chat/read-only-held {:ru "Готово предложений: {n}, но этот пример только для чтения. Дублируйте его ниже — в вашей копии они появятся снова."
                         :de "{n} {n|Vorschlag|Vorschläge} bereit, aber dieses Beispiel ist nur zum Lesen. Duplizieren Sie es unten — in Ihrer Kopie {n|entsteht er|entstehen sie} neu."
                         :en "{n} {n|proposal is|proposals are} ready, but this example is read-only. Duplicate it below and {n|it is|they are} made again in your copy."}
   :chat/concept-tag {:ru "концепт" :de "Konzept" :en "concept"}
   :chat/accept {:ru "Принять" :de "Annehmen" :en "Accept"}
   :chat/discard {:ru "Отклонить" :de "Verwerfen" :en "Discard"}
   :chat/edge-tag {:ru "связь" :de "Verknüpfung" :en "link"}
   :chat/wrong-graph {:ru "Ответ пришёл, но вы уже в другом графе — предложения не добавлены. Вернитесь в тот граф и отправьте ещё раз."
                      :de "Die Antwort kam, aber Sie sind bereits in einem anderen Graphen — die Vorschläge wurden nicht übernommen. Wechseln Sie zurück und senden Sie es erneut."
                      :en "The answer came back, but you have moved to another graph, so nothing was added. Switch back and send it again."}
   :chat/engine-prefix {:ru "Подсказка: " :de "Hinweis: " :en "Hint: "}
   :chat/sig-earlier {:ru "«{title}» упоминается раньше (стр. {p1} → {p2})"
                      :de "„{title}“ wird früher erwähnt (S. {p1} → {p2})"
                      :en "“{title}” is mentioned earlier (p. {p1} → {p2})"}
   :chat/sig-step {:ru "«{title}» — шаг {n1}, этот — шаг {n2} того же списка" :de "„{title}“ ist Schritt {n1}, dieser Schritt {n2} derselben Liste" :en "“{title}” is step {n1}, this one step {n2} of the same list"}
   :chat/sig-in-def {:ru "«{inner}» входит в определение «{outer}»"
                     :de "„{inner}“ kommt in der Definition von „{outer}“ vor"
                     :en "“{inner}” appears in the definition of “{outer}”"}
   :chat/accept-draft {:ru "Принять как черновик" :de "Als Entwurf annehmen" :en "Accept as draft"}
   :chat/question-tag {:ru "вопрос эксперту → " :de "Frage an den Experten → " :en "question for the expert → "}
   :chat/object-tag {:ru "материал"
                     :de "Material"
                     :en "material"}
   :chat/lead {:ru "Вставьте текст или прикрепите PDF, Word, веб-страницу, .md или .txt — я предложу темы, связи между ними и черновики материалов карточками; ничего не попадёт в граф без вашего «Принять». Можно и спросить: «чего не хватает в этой теме?»"
               :de "Fügen Sie Text ein oder hängen Sie PDF, Word, eine Webseite, .md oder .txt an — ich schlage Themen, ihre Verknüpfungen und Materialentwürfe als Karten vor; nichts landet ohne Ihr «Annehmen» im Graphen. Sie können auch fragen: «Was fehlt in diesem Thema?»"
               :en "Paste text or attach a PDF, Word file, web page, .md or .txt — I'll propose topics, the links between them and draft material as cards; nothing enters the graph until you accept it. You can also ask: “what is missing in this topic?”"}
   :chat/lead-data {:ru "Вставьте текст или прикрепите PDF, Word, веб-страницу, .md или .txt — я предложу узлы и связи между ними карточками; ничего не попадёт в граф без вашего «Принять». Можно и спросить: «чего не хватает в этом графе?»"
                    :de "Fügen Sie Text ein oder hängen Sie PDF, Word, eine Webseite, .md oder .txt an — ich schlage Knoten und ihre Verknüpfungen als Karten vor; nichts landet ohne Ihr «Annehmen» im Graphen. Sie können auch fragen: «Was fehlt in diesem Graphen?»"
                    :en "Paste text or attach a PDF, Word file, web page, .md or .txt — I'll propose nodes and the links between them as cards; nothing enters the graph until you accept it. You can also ask: “what is missing in this graph?”"}
   :chat/lead-onto {:ru "Вставьте текст или прикрепите PDF, Word, веб-страницу, .md или .txt — я предложу типы и связи между ними карточками; ничего не попадёт в онтологию без вашего «Принять». Можно и спросить: «каких типов не хватает?»" :de "Fügen Sie Text ein oder hängen Sie PDF, Word, eine Webseite, .md oder .txt an — ich schlage Typen und ihre Verknüpfungen als Karten vor; nichts landet ohne Ihr «Annehmen» in der Ontologie. Sie können auch fragen: «Welche Typen fehlen?»" :en "Paste text or attach a PDF, Word file, web page, .md or .txt — I'll propose types and the links between them as cards; nothing enters the ontology until you accept it. You can also ask: “which types are missing?”"}
   :chat/composer-placeholder-data {:ru "Текст, файл или вопрос ассистенту… (/ — действия, @ — узел)" :de "Text, eine Datei oder eine Frage an den Assistenten… (/ Befehle, @ ein Knoten)" :en "Text, a file or a question for the assistant… (/ commands, @ a node)"}
   :chat/composer-placeholder-onto {:ru "Текст, файл или вопрос ассистенту… (/ — действия, @ — тип)" :de "Text, eine Datei oder eine Frage an den Assistenten… (/ Befehle, @ ein Typ)" :en "Text, a file or a question for the assistant… (/ commands, @ a type)"}
   :chat/enqueue {:ru "Оставить — ответить позже в узле" :de "Behalten — später im Knoten beantworten" :en "Keep — answer later in the node"}
   :chat/hide {:ru "Скрыть" :de "Ausblenden" :en "Hide"}
   :chat/title {:ru "Ассистент" :de "Assistent" :en "Assistant"}
   :chat/model-prefix {:ru "ИИ-модель: " :de "KI-Modell: " :en "AI model: "}
   :chat/no-key {:ru "ключ не настроен" :de "kein Schlüssel konfiguriert" :en "key not configured"}
   :chat/new-conversation {:ru "Новый разговор" :de "Neuer Chat" :en "New chat"}
   :chat/settings {:ru "Настройки" :de "Einstellungen" :en "Settings"}
   :chat/minimize {:ru "Свернуть" :de "Minimieren" :en "Minimize"}
   :chat/restore {:ru "Восстановить" :de "Wiederherstellen" :en "Restore"}
   :chat/maximize {:ru "Развернуть" :de "Maximieren" :en "Maximize"}
   :chat/close {:ru "Закрыть" :de "Schließen" :en "Close"}
   :chat/thinking {:ru "думаю…" :de "denke nach…" :en "thinking…"}
   :chat/tool-running {:ru "смотрю: {tools}" :de "sehe nach: {tools}" :en "looking up: {tools}"}
   :chat/pages-suffix {:ru " стр." :de " S." :en " pg."}
   :chat/remove-file {:ru "Убрать файл" :de "Datei entfernen" :en "Remove file"}
   :chat/composer-placeholder {:ru "Материал или вопрос ассистенту… (/ — действия, @ — тема)"
                                :de "Material oder eine Frage an den Assistenten… (/ Befehle, @ ein Thema)"
                                :en "Material or a question for the assistant… (/ commands, @ a topic)"}
   :chat/attach-title {:ru "Прикрепить файл (md/txt/pdf)" :de "Datei anhängen (md/txt/pdf)" :en "Attach a file (md/txt/pdf)"}
   :chat/part-pages {:ru "стр. {from}–{to}" :de "S. {from}–{to}" :en "pp. {from}–{to}"}
   :chat/part-n {:ru "часть {i} из {n}" :de "Teil {i} von {n}" :en "part {i} of {n}"}
   :chat/inferred {:ru "вывод, не цитата" :de "Schlussfolgerung, kein Zitat" :en "inference, not a quote"}
   :chat/card-missing {:ru "Не хватает обязательных полей: {fields} — заполните, чтобы принять." :de "Es fehlen Pflichtfelder: {fields} — ausfüllen, um anzunehmen." :en "Required fields missing: {fields} — fill them in to accept."}
   :chat/looks-like {:ru "Похоже на «{title}» — не дубликат ли?" :de "Ähnelt «{title}» — ein Duplikat?" :en "Looks like «{title}» — a duplicate?"}
   :chat/cq-like {:ru "Похоже на вопрос «{q}»" :de "Ähnelt der Frage «{q}»" :en "Looks like the question «{q}»"}
   :chat/accept-all-held {:ru "{n} — посмотрите сами: похоже на дубликат, вывод или ИИ не уверен" :de "{n} — selbst prüfen: mögliches Duplikat, Schlussfolgerung oder die KI ist unsicher" :en "{n} to check yourself: a possible duplicate, an inference or the AI is unsure"}
   :chat/unsure {:ru "ИИ не уверен: {why}" :de "Die KI ist unsicher: {why}" :en "The AI is unsure: {why}"}
   ;; a reading in auto mode puts what it holds back to colleagues (conversations)
   :chat/held-conv {:ru "Предложено: {what}. ИИ не уверен: {why}. Карточка ждёт решения в ассистенте."
                    :de "Vorgeschlagen: {what}. Die KI ist unsicher: {why}. Die Karte wartet im Assistenten."
                    :en "Proposed: {what}. The AI is unsure: {why}. Its card waits in the assistant."}
   :chat/held-node {:ru "узел «{title}»" :de "der Knoten «{title}»" :en "the node «{title}»"}
   :chat/held-type {:ru "тип «{title}»" :de "der Typ «{title}»" :en "the type «{title}»"}
   :chat/held-link {:ru "связь {link}" :de "die Verbindung {link}" :en "the link {link}"}
   :chat/held-accepted {:ru "Принял(а): {name}" :de "Übernommen von {name}" :en "Accepted by {name}"}
   :chat/held-discarded {:ru "Отклонил(а): {name}" :de "Verworfen von {name}" :en "Discarded by {name}"}
   :chat/share {:ru "Поделиться этим разговором с командой" :de "Diesen Chat mit dem Team teilen" :en "Share this chat with the team"}
   :chat/shared-open {:ru "Открыть обсуждение" :de "Diskussion öffnen" :en "Open the conversation"}
   :chat/share-pending {:ru "Ещё не решено ({n}):\n{list}" :de "Noch nicht entschieden ({n}):\n{list}" :en "Not decided yet ({n}):\n{list}"}
   :chat/shared {:ru "Обсуждение начато — на {what}: коллеги увидят этот разговор." :de "Diskussion begonnen — zu {what}: Kollegen sehen diesen Chat." :en "A conversation started — on {what}: colleagues will see this chat."}
   :chat/shared-graph {:ru "графе целиком" :de "dem ganzen Graphen" :en "the whole graph"}
   :chat/accept-all-topics {:ru "Принять все темы ({n})" :de "Alle Themen annehmen ({n})" :en "Accept all topics ({n})"}
   :chat/accept-all-topics-data {:ru "Принять все узлы ({n})" :de "Alle Knoten annehmen ({n})" :en "Accept all nodes ({n})"}
   :chat/accept-all-links {:ru "Принять все связи ({n})" :de "Alle Verknüpfungen annehmen ({n})" :en "Accept all links ({n})"}
   :chat/missing-steps-tag {:ru "Пропущенные шаги" :de "Fehlende Schritte" :en "Missing steps"}
   :chat/missing-steps-lead {:ru "В списке «{list}» у этих шагов нет узла — ни связать, ни упорядочить их нельзя:" :de "In der Liste „{list}“ haben diese Schritte keinen Knoten — sie lassen sich weder verknüpfen noch ordnen:" :en "In the list “{list}” these steps have no node, so nothing can link or order them:"}
   :chat/missing-steps-read {:ru "Прочитать эти шаги ещё раз" :de "Diese Schritte noch einmal lesen" :en "Read these steps again"}
   :chat/missing-steps-skip {:ru "Не нужно" :de "Nicht nötig" :en "Not needed"}
   :chat/missing-steps-reading {:ru "Читаю ещё раз шаги {steps}." :de "Ich lese die Schritte {steps} noch einmal." :en "Reading steps {steps} again."}
   :chat/missing-steps-none {:ru "У шагов этого списка уже есть узлы — читать нечего." :de "Die Schritte dieser Liste haben schon Knoten — nichts zu lesen." :en "The steps of this list already have nodes — nothing to read."}
   :chat/missing-steps-done {:ru "Шаги прочитаны, предложено узлов: {c}." :de "Schritte gelesen, vorgeschlagene Knoten: {c}." :en "Steps read, nodes proposed: {c}."}
   :chat/reply-not-json {:ru "ответ ИИ-модели не в нужном виде (нет JSON)" :de "die Antwort des KI-Modells hat nicht die erwartete Form (kein JSON)" :en "the AI model's reply is not in the expected form (no JSON)"}
   :chat/part-split {:ru "{part}: ответ не уместился — читаю эту часть двумя половинами." :de "{part}: Die Antwort war zu lang — ich lese diesen Teil in zwei Hälften." :en "{part}: the reply did not fit — reading this part in two halves."}
   :chat/step-topics {:ru "ищу темы" :de "suche Themen" :en "finding topics"}
   :chat/step-topics-data {:ru "ищу узлы" :de "suche Knoten" :en "finding nodes"}
   :chat/parts-count {:ru "частей: {n}" :de "{n} {n|Teil|Teile}" :en "{n} {n|part|parts}"}
   :chat/parts-list {:ru "Части документа" :de "Teile des Dokuments" :en "Parts of the document"}
   :chat/part-status-done {:ru "{part} — прочитано" :de "{part} — gelesen" :en "{part} — read"}
   :chat/part-status-reading {:ru "{part} — читаю" :de "{part} — wird gelesen" :en "{part} — being read"}
   :chat/part-status-failed {:ru "{part} — ошибка: {error}" :de "{part} — Fehler: {error}" :en "{part} — failed: {error}"}
   :chat/part-status-waiting {:ru "{part} — ждёт" :de "{part} — wartet" :en "{part} — waiting"}
   :chat/seconds {:ru "{n} с" :de "{n} s" :en "{n} s"}
   :chat/found {:ru "Найдено:" :de "Gefunden:" :en "Found:"}
   :chat/found-topics {:ru "темы" :de "Themen" :en "topics"}
   :chat/found-topics-data {:ru "узлы" :de "Knoten" :en "nodes"}
   :chat/found-links {:ru "связи" :de "Verknüpfungen" :en "links"}
   :chat/found-questions {:ru "вопросы" :de "Fragen" :en "questions"}
   :chat/found-types {:ru "типы" :de "Typen" :en "types"}
   :chat/found-relations {:ru "связи" :de "Beziehungen" :en "relations"}
   :chat/step-types {:ru "ищу типы и связи" :de "suche Typen und Beziehungen" :en "finding types and relations"}
   :chat/vocab-moved {:ru "Вы перешли в другой граф — чтение остановлено. Пришедшие карточки ждут в «{graph}»: вернитесь туда, чтобы их разобрать." :de "Sie haben den Graphen gewechselt — das Lesen ist angehalten. Die gekommenen Karten warten in „{graph}“: kehren Sie dorthin zurück, um sie zu entscheiden." :en "You switched graphs — reading stopped. The cards that came wait in «{graph}»: go back there to decide them."}
   :chat/step-links {:ru "оцениваю связи" :de "prüfe Verknüpfungen" :en "judging links"}
   :chat/stop {:ru "Стоп" :de "Stopp" :en "Stop"}
   :chat/parts-done {:ru "Материал прочитан (частей: {n}), предложено тем: {c}."
                     :de "Material gelesen (Teile: {n}), vorgeschlagene Themen: {c}."
                     :en "Material read (parts: {n}), topics proposed: {c}."}
   :chat/parts-done-data {:ru "Документ прочитан (частей: {n}), предложено узлов: {c}."
                          :de "Dokument gelesen (Teile: {n}), vorgeschlagene Knoten: {c}."
                          :en "Document read (parts: {n}), nodes proposed: {c}."}
   :chat/parts-stopped {:ru "Остановлено: прочитано частей {i} из {n}, предложено тем: {c}. Чтение можно продолжить ниже."
                        :de "Nach {i} von {n} {n|Teil|Teilen} angehalten, vorgeschlagene Themen: {c}. Unten lässt sich weiterlesen."
                        :en "Stopped after {i} of {n} {n|part|parts}, topics proposed: {c}. Reading can be continued below."}
   :chat/parts-stopped-data {:ru "Остановлено: прочитано частей {i} из {n}, предложено узлов: {c}. Чтение можно продолжить ниже."
                             :de "Nach {i} von {n} {n|Teil|Teilen} angehalten, vorgeschlagene Knoten: {c}. Unten lässt sich weiterlesen."
                             :en "Stopped after {i} of {n} {n|part|parts}, nodes proposed: {c}. Reading can be continued below."}
   ;; documents read on the server (chat/run-card, harness slice 1)
   :chat/run-started {:ru "Читаю на сервере (документов: {n}) — можно закрыть вкладку, чтение продолжится." :de "Ich lese auf dem Server ({n} {n|Dokument|Dokumente}) — der Tab darf geschlossen werden, das Lesen geht weiter." :en "Reading on the server ({n} {n|document|documents}) — you may close the tab, the reading goes on."}
   :chat/run-progress {:ru "частей прочитано: {done} из {n} · кандидатов: {c}" :de "{done} von {n} {n|Teil|Teilen} gelesen · Kandidaten: {c}" :en "{done} of {n} {n|part|parts} read · candidates: {c}"}
   :chat/run-offered {:ru "Чтение закончено: предлагаю {n} — карточками ниже, каждая с цитатами." :de "Lesen beendet: {n} {n|Vorschlag|Vorschläge} — als Karten unten, jede mit ihren Zitaten." :en "Reading finished: {n} {n|proposal|proposals} — as cards below, each with its quotes."}
   :chat/run-transcript {:ru "Ход работы" :de "Verlauf" :en "Transcript"}
   :chat/run-transcript-empty {:ru "Пока ничего не сделано." :de "Noch nichts getan." :en "Nothing done yet."}
   ;; the transcript page of a server session (loretile.trajectory)
   :chat/traj-open {:ru "Траектория" :de "Verlauf als Baum" :en "Trajectory"}
   :chat/traj-title {:ru "Ход сессии" :de "Ablauf der Sitzung" :en "Session transcript"}
   :chat/traj-back {:ru "← К ассистенту" :de "← Zum Assistenten" :en "← Back to the assistant"}
   :chat/traj-tab-trajectory {:ru "Траектория" :de "Verlauf als Baum" :en "Trajectory"}
   :chat/traj-tab-conversation {:ru "Разговор" :de "Gespräch" :en "Conversation"}
   :chat/traj-tree {:ru "Шаги чтения" :de "Schritte des Lesens" :en "Steps of the reading"}
   :chat/traj-gone {:ru "Этой сессии нет — или она не ваша." :de "Diese Sitzung gibt es nicht — oder sie gehört nicht Ihnen." :en "This session does not exist — or it is not yours."}
   :chat/traj-ms {:ru "{n} мс" :de "{n} ms" :en "{n} ms"}
   :chat/traj-s {:ru "{n} с" :de "{n} s" :en "{n} s"}
   :chat/traj-units {:ru "{in} → {out}" :de "{in} → {out}" :en "{in} → {out}"}
   :chat/traj-cost-title {:ru "единиц текста: прочитано → написано" :de "Texteinheiten: gelesen → geschrieben" :en "units of text: read → written"}
   :chat/traj-cost {:ru "{n} из дневного лимита" :de "{n} vom Tageslimit" :en "{n} of today's limit"}
   :chat/traj-total-time {:ru "Время работы" :de "Arbeitszeit" :en "Time working"}
   :chat/traj-total-units {:ru "Единиц текста" :de "Texteinheiten" :en "Units of text"}
   :chat/traj-total-calls {:ru "Вызовов ИИ-модели" :de "KI-Modell-Aufrufe" :en "AI model calls"}
   :chat/traj-total-retries {:ru "Повторов" :de "Wiederholungen" :en "Retries"}
   :chat/traj-total-cost {:ru "Стоимость" :de "Kosten" :en "Cost"}
   :chat/traj-total-failed {:ru "Не удалось" :de "Fehlgeschlagen" :en "Failed"}
   :chat/traj-kind-part {:ru "Часть документа" :de "Teil eines Dokuments" :en "A document's part"}
   :chat/traj-kind-model {:ru "Вызов ИИ-модели" :de "KI-Modell-Aufruf" :en "AI model call"}
   :chat/traj-task {:ru "Задача: {task}" :de "Aufgabe: {task}" :en "Task: {task}"}
   :chat/traj-model {:ru "ИИ-модель: {model}" :de "KI-Modell: {model}" :en "AI model: {model}"}
   :chat/traj-reply {:ru "Ответ: {n} {n|символ|символа|символов}" :de "Antwort: {n} Zeichen" :en "Reply: {n} {n|character|characters}"}
   :chat/traj-retried {:ru "повторено {n} {n|раз|раза|раз}" :de "{n}-mal wiederholt" :en "tried again {n} {n|time|times}"}
   :chat/traj-retried-why {:ru "повторено {n} {n|раз|раза|раз} — {why}" :de "{n}-mal wiederholt — {why}" :en "tried again {n} {n|time|times} — {why}"}
   :chat/traj-documents {:ru "Документов: {d}, частей: {p}" :de "Dokumente: {d}, Teile: {p}" :en "Documents: {d}, parts: {p}"}
   :chat/traj-candidates {:ru "Кандидаты ({n}):" :de "Kandidaten ({n}):" :en "Candidates ({n}):"}
   :chat/traj-passages {:ru "Цитат: {n}" :de "Zitate: {n}" :en "Passages: {n}"}
   :chat/traj-contradictions {:ru "Противоречия ({n}):" :de "Widersprüche ({n}):" :en "Contradictions ({n}):"}
   :chat/traj-questions {:ru "Вопросы ({n}):" :de "Fragen ({n}):" :en "Questions ({n}):"}
   ;; a compaction names what it replaced (chat/summary-view)
   :chat/ctx-replaced {:ru "Сжато ранних сообщений: {n}" :de "{n} frühere {n|Nachricht|Nachrichten} zusammengefasst" :en "Summarised {n} earlier {n|message|messages}"}
   :chat/ctx-show {:ru "Показать их" :de "Zeigen" :en "Show them"}
   :chat/ctx-hide {:ru "Скрыть" :de "Ausblenden" :en "Hide them"}
   :chat/ctx-not-kept {:ru "Ещё {n} уже не {n|хранится|хранятся|хранятся}: в беседе остаются последние сообщения." :de "{n} weitere {n|ist|sind} nicht mehr gespeichert: das Gespräch behält die letzten Nachrichten." :en "{n} more {n|is|are} no longer kept: a sitting keeps its latest messages."}
   :chat/run-step {:ru "шаг: {status} · прочитано {in}, написано {out} · {ms} мс" :de "Schritt: {status} · gelesen {in}, geschrieben {out} · {ms} ms" :en "step: {status} · read {in}, wrote {out} · {ms} ms"}
   :chat/run-needs-graph {:ru "Несколько документов сразу читаются в граф данных — откройте его и приложите их снова." :de "Mehrere Dokumente auf einmal werden in einen Datengraphen gelesen — öffnen Sie ihn und hängen Sie sie erneut an." :en "Several documents at once are read into a data graph — open one and attach them again."}
   :chat/session-loaded {:ru "Сессия «{title}» загружена." :de "Sitzung „{title}“ geladen." :en "Session \"{title}\" loaded."}
   ;; kept sessions and topic memory (loretile.memory)
   :chat/run-keep {:ru "Сохранить" :de "Behalten" :en "Keep"}
   :chat/memory-used {:ru "Использована память ({n})" :de "Genutztes Gedächtnis ({n})" :en "Used memory ({n})"}
   :chat/memory-from {:ru "— из вашей сессии «{title}» от {day}" :de "— aus Ihrer Sitzung „{title}“ vom {day}" :en "— from your session \"{title}\" of {day}"}
   :chat/memory-drop {:ru "Не использовать" :de "Nicht verwenden" :en "Don't use"}
   :chat/memory-stale {:ru "может быть устаревшим — сейчас: {now}" :de "möglicherweise veraltet — jetzt: {now}" :en "may be out of date — now: {now}"}
   :chat/memory-gone {:ru "больше не действуют: {n}" :de "nicht mehr gültig: {n}" :en "no longer hold: {n}"}
   :chat/traj-memory-offered {:ru "Предложено ассистенту" :de "Dem Assistenten angeboten" :en "Offered to the assistant"}
   :chat/traj-memory-dropped {:ru "Убрано: «Не использовать»" :de "Entfernt: „Nicht verwenden“" :en "Dropped: \"Don't use\""}
   :chat/fold-size {:ru "Свёрнуто сообщений: {n} · контекст {before} → {after} единиц текста" :de "{n} {n|Nachricht|Nachrichten} gefaltet · Kontext {before} → {after} Texteinheiten" :en "{n} {n|message|messages} folded · context {before} → {after} units of text"}
   :chat/session-row {:ru "{when} · документов {docs} · кандидатов {c} · {state}" :de "{when} · {docs} {docs|Dokument|Dokumente} · {c} {c|Kandidat|Kandidaten} · {state}" :en "{when} · {docs} {docs|document|documents} · {c} {c|candidate|candidates} · {state}"}
   :chat/session-sitting {:ru "прежняя беседа" :de "frühere Unterhaltung" :en "earlier conversation"}
   :chat/session-expires-soon {:ru "скоро удалится" :de "wird bald gelöscht" :en "expires soon"}
   :chat/action-load-session {:ru "Загрузить сессию «{title}» от {when}?" :de "Sitzung „{title}“ vom {when} laden?" :en "Load the session \"{title}\" from {when}?"}
   ;; before a server read starts: what it costs (chat/run-estimate-card)
   :chat/run-estimate {:ru "Прочитать на сервере: частей {parts}, около {tokens} единиц текста." :de "Auf dem Server lesen: {parts} {parts|Teil|Teile}, etwa {tokens} Texteinheiten." :en "Read on the server: {parts} {parts|part|parts}, about {tokens} units of text."}
   :chat/run-estimate-share {:ru "Это около {pct}% того, что осталось от дневного лимита." :de "Das sind etwa {pct} % dessen, was vom Tageslimit übrig ist." :en "That is about {pct}% of what is left of today's limit."}
   :chat/run-go {:ru "Читать" :de "Lesen" :en "Read"}
   ;; a document going up to the server's file store before a server read (chat/upload-card)
   :chat/upload-progress {:ru "Загружено {pct}%" :de "{pct} % hochgeladen" :en "{pct}% uploaded"}
   :chat/run-cancelled {:ru "Не читаю." :de "Nicht gelesen." :en "Not read."}
   :chat/run-resume {:ru "Продолжить" :de "Fortsetzen" :en "Resume"}
   :chat/run-too-big {:ru "Это больше, чем сервер читает за один раз: разделите документы." :de "Das ist mehr, als der Server auf einmal liest: teilen Sie die Dokumente auf." :en "That is more than the server reads at once: split the documents."}
   :chat/run-too-many {:ru "У вас уже читается столько документов, сколько можно сразу: остановите одно чтение или дождитесь его конца." :de "Bei Ihnen laufen schon so viele Lesevorgänge, wie gleichzeitig erlaubt sind: stoppen Sie einen oder warten Sie, bis er endet." :en "You already have as many readings running as are allowed at once: stop one, or wait for it to end."}
   ;; why a server read waits, stopped or failed (sessions.clj's codes, chat/run-why)
   :chat/run-why-daily-cap {:ru "ждёт: дневной лимит исчерпан" :de "wartet: das Tageslimit ist erreicht" :en "waiting: today's limit is used up"}
   :chat/run-why-retried {:ru "ассистент был недоступен ({a})" :de "der Assistent war nicht erreichbar ({a})" :en "the assistant was unavailable ({a})"}
   :chat/run-why-retry {:ru "ассистент сейчас недоступен ({a}) — попробую ещё раз" :de "der Assistent ist gerade nicht erreichbar ({a}) — ich versuche es erneut" :en "the assistant is unavailable right now ({a}) — trying again"}
   :chat/run-why-not-configured {:ru "ассистент на сервере не настроен" :de "der Assistent ist auf dem Server nicht eingerichtet" :en "the assistant is not set up on the server"}
   :chat/run-why-model-refused {:ru "ассистент отказал в запросе (код {a})" :de "der Assistent hat die Anfrage abgelehnt (Code {a})" :en "the assistant refused the request (code {a})"}
   :chat/run-why-retries {:ru "часть {a} не прочитана после нескольких попыток ({b})" :de "Teil {a} nach mehreren Versuchen nicht gelesen ({b})" :en "part {a} was not read after several tries ({b})"}
   :chat/run-why-token-limit {:ru "достигнут предел одного чтения ({a} единиц текста)" :de "die Grenze eines Lesevorgangs ist erreicht ({a} Texteinheiten)" :en "one reading's limit is reached ({a} units of text)"}
   :chat/run-why-cap-day-ended {:ru "остановлено: дневной лимит {a} кончился, а новый день без вас не тратится — «Продолжить»" :de "gestoppt: das Tageslimit vom {a} ist aufgebraucht, der neue Tag wird nicht ohne Sie verbraucht — „Fortsetzen“" :en "stopped: the limit of {a} was used up, and a new day is not spent without you — Resume"}
   :chat/run-why-internal {:ru "ошибка: {a}" :de "Fehler: {a}" :en "error: {a}"}
   :chat/run-why-session-old {:ru "Это чтение сделано прежней версией: его можно смотреть, но не продолжить" :de "Dieser Lesevorgang stammt aus einer älteren Version: er lässt sich ansehen, aber nicht fortsetzen" :en "This reading was made by an older version and can be read but not continued"}
   :chat/edit-nothing-left {:ru "«{title}»: менять больше нечего — граф уже говорит то же." :de "«{title}»: nichts mehr zu ändern — der Graph sagt schon dasselbe." :en "«{title}»: nothing left to change — the graph already says the same."}
   ;; the transcript's tool calls in the reader's words (chat/call-words)
   :chat/run-tool-read {:ru "чтение части" :de "Teil lesen" :en "read a part"}
   :chat/run-tool-merge {:ru "слияние" :de "Zusammenführen" :en "merge"}
   :chat/run-merge {:ru "Слияние одинаковых" :de "Gleiches zusammenführen" :en "Merging the same"}
   :chat/run-merge-input {:ru "открытых кандидатов: {n}" :de "offene Kandidaten: {n}" :en "open candidates: {n}"}
   :chat/run-result-part {:ru "кандидатов {c}, противоречий {x}" :de "{c} {c|Kandidat|Kandidaten}, {x} {x|Widerspruch|Widersprüche}" :en "{c} {c|candidate|candidates}, {x} {x|contradiction|contradictions}"}
   :chat/run-result-dropped {:ru "отброшено ссылок не на цитату: {n}" :de "verworfene Verweise, die auf kein Zitat zeigen: {n}" :en "references to no quote dropped: {n}"}
   :chat/run-result-merge {:ru "слито {n}" :de "{n} zusammengeführt" :en "{n} merged"}
   :chat/run-tool-link {:ru "связи между найденным" :de "Verknüpfungen des Gefundenen" :en "links between what was found"}
   :chat/run-tool-settle {:ru "сверка с графом и вопросы" :de "Abgleich mit dem Graphen und Fragen" :en "checked against the graph, questions asked"}
   :chat/run-link-input {:ru "пар, где связь вероятна: {n}" :de "Paare mit wahrscheinlicher Verknüpfung: {n}" :en "pairs likely linked: {n}"}
   :chat/run-result-links {:ru "связей {n}" :de "{n} {n|Verknüpfung|Verknüpfungen}" :en "{n} {n|link|links}"}
   :chat/run-result-questions {:ru "вопросов {n}" :de "{n} {n|Frage|Fragen}" :en "{n} {n|question|questions}"}
   :chat/run-result-settle {:ru "расхождений с графом {x}, вопросов в обсуждения {q}" :de "{x} {x|Abweichung|Abweichungen} vom Graphen, {q} {q|Frage|Fragen} in Gespräche" :en "{x} {x|difference|differences} from the graph, {q} {q|question|questions} put to conversations"}
   ;; a contradiction a server reading found (chat card-view :contradiction): which side is right
   :chat/contra-tag {:ru "противоречие" :de "Widerspruch" :en "contradiction"}
   :chat/contra-graph {:ru "В графе: «{value}»{by}" :de "Im Graphen: «{value}»{by}" :en "The graph says «{value}»{by}"}
   :chat/contra-graph-by {:ru ", принял {name}" :de ", angenommen von {name}" :en ", accepted by {name}"}
   :chat/contra-graph-stands {:ru "Пока вы не решите, остаётся значение графа." :de "Bis Sie entscheiden, bleibt der Wert des Graphen." :en "Until you decide, the graph's value stands."}
   :chat/contra-pick {:ru "Верно это" :de "Das stimmt" :en "This one is right"}
   :chat/contra-keep {:ru "Оставить как в графе" :de "Wie im Graphen lassen" :en "Keep the graph's"}
   ;; a long document's reading that stopped before its last part (chat/reading-card)
   :chat/resume-title {:ru "Чтение прервано" :de "Lesen unterbrochen" :en "Reading interrupted"}
   :chat/resume-read {:ru "прочитано частей: {i} из {n}" :de "{i} von {n} {n|Teil|Teilen} gelesen" :en "{i} of {n} {n|part|parts} read"}
   :chat/resume-from {:ru "Продолжить чтение с части {i} из {n}" :de "Weiterlesen ab Teil {i} von {n}" :en "Continue reading from part {i} of {n}"}
   :chat/resume-failed {:ru "Перечитать неудавшиеся части ({n})" :de "Fehlgeschlagene Teile neu lesen ({n})" :en "Re-read failed parts ({n})"}
   :chat/resume-open {:ru "Откройте «{title}», чтобы продолжить" :de "«{title}» öffnen, um weiterzulesen" :en "Open «{title}» to continue"}
   :chat/resume-dismiss {:ru "Не продолжать" :de "Verwerfen" :en "Dismiss"}
   :chat/resume-no-text {:ru "Текст «{name}» больше не читается — прикрепите файл снова, чтобы продолжить."
                         :de "Der Text von «{name}» ist nicht mehr lesbar — hängen Sie die Datei erneut an, um weiterzulesen."
                         :en "The text of «{name}» can no longer be read — attach the file again to continue."}
   :chat/reading-again {:ru "«{name}» уже читался: прочитано частей {i} из {n}. Продолжите чтение ниже — или отправьте файл, чтобы прочитать его заново."
                        :de "«{name}» wurde schon teilweise gelesen: {i} von {n} {n|Teil|Teilen}. Unten weiterlesen — oder die Datei senden, um sie von vorn zu lesen."
                        :en "«{name}» was partly read: {i} of {n} {n|part|parts}. Continue reading below — or send the file to read it from the start."}
   :chat/reviewed {:ru "Разобрано {d} из {n}" :de "{d} von {n} erledigt" :en "{d} of {n} reviewed"}
   :chat/more-cards {:ru "ещё {n} — появятся по мере разбора" :de "noch {n} — erscheinen nach und nach" :en "{n} more — they appear as you go"}
   :chat/links-waiting {:ru "связей ждут принятия своих тем: {n}" :de "Verknüpfungen warten auf ihre Themen: {n}" :en "links waiting for their topics: {n}"}
   :chat/links-waiting-data {:ru "связей ждут принятия своих узлов: {n}" :de "Verknüpfungen warten auf ihre Knoten: {n}" :en "links waiting for their nodes: {n}"}
   :chat/question-short {:ru "вопрос эксперту" :de "Frage an den Experten" :en "question for the expert"}
   :chat/cards-other-graph {:ru "Эти предложения — для графа «{title}». Откройте его, чтобы разобрать."
                            :de "Diese Vorschläge gehören zum Graphen „{title}“. Öffnen Sie ihn, um sie zu prüfen."
                            :en "These proposals belong to the graph “{title}”. Open it to review them."}
   :chat/switch-graph {:ru "Открыть граф" :de "Graph öffnen" :en "Open graph"}
   :chat/new-with-cards {:ru "Не разобрано предложений: {n}." :de "Nicht geprüfte Vorschläge: {n}." :en "Undecided proposals: {n}."}
   :chat/keep-for-later {:ru "Отложить" :de "Für später aufheben" :en "Keep for later"}
   :chat/discard-rest {:ru "Отклонить все" :de "Alle verwerfen" :en "Discard all"}
   :chat/cancel {:ru "Отмена" :de "Abbrechen" :en "Cancel"}
   :chat/send {:ru "Отправить" :de "Senden" :en "Send"}
   :chat/draft-exercises {:ru "Предложить упражнения (ИИ)" :de "Übungen vorschlagen (KI)" :en "Draft exercises (AI)"}
   :chat/draft-exercises-request {:ru "Предложи упражнения с запуском по теме «{title}»" :de "Schlage ausführbare Übungen zum Thema „{title}“ vor" :en "Draft runnable exercises on “{title}”"}
   :chat/exercises-result {:ru "Предложено {n}, прошли проверку запуском {k}. Каждое — на карточке ниже: решение выполнено, неверные ответы отвергнуты." :de "{n} vorgeschlagen, {k} haben die Prüfung durch Ausführen bestanden. Jede steht unten auf einer Karte: Lösung ausgeführt, falsche Antworten abgelehnt." :en "{n} drafted, {k} passed the run check. Each is on a card below: solution executed, wrong answers rejected."}
   :chat/exercise-dropped {:ru "Отброшено «{stem}»: " :de "Verworfen „{stem}“: " :en "Dropped “{stem}”: "}
   :chat/exercise-tag {:ru "Упражнение" :de "Übung" :en "Exercise"}
   :chat/check-rows {:ru "сверка строк" :de "Zeilenvergleich" :en "row comparison"}
   :chat/exercise-verified {:ru "Проверено запуском: решение проходит свою проверку, неверных ответов отвергнуто — {n}." :de "Durch Ausführen geprüft: die Lösung besteht ihre Prüfung, abgelehnte falsche Antworten: {n}." :en "Checked by running it: the solution passes its own check, wrong answers rejected: {n}."}
   :chat/tool-used {:ru "запрос: {tool}" :de "Abfrage: {tool}" :en "looked up: {tool}"}
   :chat/ui-invalid {:ru "Интерактивную часть ответа показать не удалось." :de "Der interaktive Teil der Antwort ließ sich nicht anzeigen." :en "The interactive part of this answer could not be shown."}
   :chat/tool-refused {:ru "не выполнено: {tool}" :de "nicht ausgeführt: {tool}" :en "not run: {tool}"}
   :chat/tool-stalled {:ru "Ассистент дважды повторил запрос, который нельзя выполнить, и на этом остановлен; ответ собран из того, что найдено." :de "Der Assistent hat eine Abfrage wiederholt, die sich nicht ausführen lässt, und wurde angehalten; die Antwort beruht auf dem Gefundenen." :en "The assistant repeated a lookup that cannot run and was stopped; the answer uses what was found."}
   :chat/tool-limit {:ru "Ассистент хотел смотреть дальше, но 30 кругов поиска — предел; ответ собран из того, что найдено." :de "Der Assistent wollte weiter suchen, aber 30 Suchrunden sind die Grenze; die Antwort beruht auf dem Gefundenen." :en "The assistant wanted to keep looking, but 30 rounds of lookups is the limit; the answer uses what was found."}
   :chat/version-tag {:ru "Новая версия?" :de "Neue Version?" :en "A new version?"}
   :chat/version-q {:ru "«{new}» — новая версия «{old}», который уже в базе?" :de "Ist „{new}“ eine neue Version von „{old}“, das schon im Graphen ist?" :en "Is “{new}” a new version of “{old}”, already in the graph?"}
   :chat/version-yes {:ru "Да, новая версия" :de "Ja, neue Version" :en "Yes, a new version"}
   :chat/version-no {:ru "Нет, отдельный документ" :de "Nein, ein eigenes Dokument" :en "No, a separate document"}
   :chat/reversion-made {:ru "По старой версии «{old}» написано тем: {n}. По каждой решите — только правки или изменился смысл." :de "Aus der alten Version von „{old}“ {n|stammt|stammen} {n} {n|Thema|Themen}. Entscheiden Sie für jedes: nur Korrekturen oder geänderter Sinn." :en "{n} {n|topic was|topics were} written from the old version of “{old}”. Decide for each: just corrections, or the meaning changed."}
   :chat/reversion-none {:ru "По старой версии «{old}» ничего не написано — помечать нечего." :de "Aus der alten Version von „{old}“ stammt nichts — es gibt nichts zu markieren." :en "Nothing was written from the old version of “{old}” — nothing to flag."}
   :chat/reversion-sorted {:ru "По старой версии «{old}» написано тем: {n}. Цитата изменилась у {c}, осталась прежней у {k}, проверить нечем у {u}. Начните с изменившихся."
                           :de "Aus der alten Version von „{old}“ {n|stammt|stammen} {n} {n|Thema|Themen}. Bei {c} hat sich das Zitat geändert, bei {k} ist es unverändert, {u} {u|lässt|lassen} sich nicht prüfen. Beginnen Sie mit den geänderten."
                           :en "{n} {n|topic was|topics were} written from the old version of “{old}”. For {c} the quoted passage changed, for {k} it is unchanged, {u} cannot be checked. Start with the changed ones."}
   :chat/reversion-sorted-data {:ru "По старой версии «{old}» написано узлов: {n}. Цитата изменилась у {c}, осталась прежней у {k}, проверить нечем у {u}. Начните с изменившихся."
                                :de "Aus der alten Version von „{old}“ {n|stammt|stammen} {n} Knoten. Bei {c} hat sich das Zitat geändert, bei {k} ist es unverändert, {u} {u|lässt|lassen} sich nicht prüfen. Beginnen Sie mit den geänderten."
                                :en "{n} {n|node was|nodes were} written from the old version of “{old}”. For {c} the quoted passage changed, for {k} it is unchanged, {u} cannot be checked. Start with the changed ones."}
   :chat/reversion-changed-quote {:ru "Этого места в новой версии нет: «{q}»" :de "Diese Stelle fehlt in der neuen Version: „{q}“" :en "This passage is gone from the new version: “{q}”"}
   :chat/reversion-kept {:ru "Тем, чья цитата осталась в новой версии без изменений: {n}." :de "Themen, deren Zitat in der neuen Version unverändert steht: {n}." :en "Topics whose quoted passage is unchanged in the new version: {n}."}
   :chat/reversion-kept-data {:ru "Узлов, чья цитата осталась в новой версии без изменений: {n}." :de "Knoten, deren Zitat in der neuen Version unverändert steht: {n}." :en "Nodes whose quoted passage is unchanged in the new version: {n}."}
   :chat/reversion-kept-patch {:ru "Все — только правки" :de "Alle — nur Korrekturen" :en "All — just corrections"}
   :chat/reversion-kept-split {:ru "Разобрать по одной" :de "Einzeln prüfen" :en "Review one by one"}
   :chat/reversion-tag {:ru "Новая версия источника" :de "Neue Quellversion" :en "New source version"}
   :chat/reversion-q {:ru "Изменился ли смысл того, что написано по старой версии?" :de "Hat sich der Sinn dessen geändert, was aus der alten Version geschrieben wurde?" :en "Did the meaning of what was written from the old version change?"}
   :chat/reversion-patch {:ru "Только правки" :de "Nur Korrekturen" :en "Just corrections"}
   :chat/reversion-material {:ru "Изменился смысл" :de "Sinn geändert" :en "The meaning changed"}
   :chat/action-tag {:ru "Предлагаю" :de "Vorschlag" :en "Suggested"}
   :chat/action-hide {:ru "Скрыть" :de "Ausblenden" :en "Hide"}
   :chat/action-delete-view {:ru "Удалить вид «{title}»" :de "Ansicht „{title}“ löschen" :en "Delete the view «{title}»"}
   :chat/action-go-topic {:ru "Открыть тему «{title}»" :de "Thema „{title}“ öffnen" :en "Open the topic “{title}”"}
   :chat/action-start-course {:ru "Открыть курс «{title}» как ученик" :de "Kurs „{title}“ als Lernende öffnen" :en "Open the course “{title}” as a learner"}
   :chat/action-create-graph {:ru "Создать граф «{title}» · {ontology}" :de "Graph „{title}“ anlegen · {ontology}" :en "Create the graph “{title}” · {ontology}"}
   :chat/action-open-graph {:ru "Открыть граф «{title}»" :de "Graph „{title}“ öffnen" :en "Open the graph “{title}”"}
   :chat/graph-opened {:ru "Открыт граф «{title}»." :de "Graph „{title}“ ist geöffnet." :en "The graph “{title}” is open."}
   :chat/action-apply-changeset {:ru "Взять изменение «{title}»" :de "Änderung „{title}“ übernehmen" :en "Take up the changeset “{title}”"}
   :chat/changeset-picked {:ru "Изменение «{title}»: читаю его против графа — новое, правки и удаления придут карточками." :de "Änderung „{title}“: ich lese sie gegen den Graphen — Neues, Korrekturen und Entfernungen kommen als Karten." :en "Changeset “{title}”: reading it against the graph — new things, edits and removals come as cards."}
   :chat/action-draft {:ru "Предложить упражнения по теме «{title}»" :de "Übungen zum Thema „{title}“ vorschlagen" :en "Draft exercises for “{title}”"}
   ;; --- the ontology interview (wiki/Profiles.md §CQ) ---
   :chat/mode-ontology {:ru "режим онтологии" :de "Ontologiemodus" :en "ontology mode"}
   :chat/onto-opening {:ru "Соберём онтологию этого графа. Для чего он: кто будет им пользоваться — программы, которые читают граф, новые сотрудники, поддержка? Опишите в двух словах, и я задам пару уточняющих вопросов." :de "Bauen wir die Ontologie dieses Graphen. Wofür ist er: wer wird ihn nutzen — Programme, die den Graphen lesen, neue Mitarbeiter, der Support? Beschreiben Sie es kurz, dann stelle ich ein paar Rückfragen." :en "Let's build this graph's ontology. What is it for: who will use it — programs that read the graph, new hires, support? Describe it briefly and I will ask a few follow-up questions."}
   ;; the interview started from FIBO (issue #17): where each type and relation on a card comes from
   :chat/onto-fibo-start {:ru "Начнём с модуля FIBO «кредитный риск»: стороны и их роли (заёмщик, кредитор, гарант), юрлица, владение и контроль, кредиты и кредитные линии, залоги, гарантии, валюты, рейтинги и кредитные события уже есть. Для чего ваш граф? Я спрошу только о том, чего в FIBO нет." :de "Wir beginnen mit dem FIBO-Modul „Kreditrisiko“: Parteien und ihre Rollen (Kreditnehmer, Kreditgeber, Garant), Rechtsträger, Eigentum und Kontrolle, Kredite und Kreditlinien, Sicherheiten, Garantien, Währungen, Ratings und Kreditereignisse sind schon da. Wofür ist Ihr Graph? Ich frage nur nach dem, was FIBO fehlt." :en "We start from FIBO's credit-risk module: parties and their roles (borrower, lender, guarantor), legal entities, ownership and control, loans and credit facilities, collateral, guaranties, currencies, ratings and credit events are there already. What is your graph for? I will ask only about what FIBO lacks."}
   :chat/origin-from-fibo {:ru "из FIBO" :de "aus FIBO" :en "from FIBO"}
   :chat/origin-adapted {:ru "по мотивам FIBO" :de "nach FIBO angepasst" :en "adapted from FIBO"}
   :chat/origin-added {:ru "добавлено" :de "hinzugefügt" :en "added"}
   :chat/onto-doc-later {:ru "Документы — после онтологии: сначала договоримся о типах и связях, потом разберу документ." :de "Dokumente kommen nach der Ontologie: erst die Typen und Verknüpfungen, dann das Dokument." :en "Documents come after the ontology: the types and links first, then the document."}
   :chat/cq-tag {:ru "вопрос к графу" :de "Frage an den Graphen" :en "question to the graph"}
   :chat/cq-asks-from {:ru "спрашивают о:" :de "gefragt über:" :en "asked about:"}
   :chat/profile-next-tag {:ru "Онтология" :de "Ontologie" :en "Ontology"}
   :chat/profile-next-lead {:ru "Принято вопросов: {n}. Из принятых соберётся онтология: типы узлов и связи, каждая — ради вопроса." :de "Angenommene Fragen: {n}. Aus ihnen entsteht die Ontologie: Knotentypen und Verknüpfungen, jede für eine Frage." :en "Questions accepted: {n}. The ontology is built from them: node types and links, each for a question."}
   :chat/relation-ordering {:ru "задаёт порядок шагов" :de "ordnet die Schritte" :en "orders the steps"}
   :chat/sig-sentence {:ru "оба названы в одном предложении" :de "beide im selben Satz genannt" :en "both named in one sentence"}
   :chat/onto-decide-rest {:ru "Осталось решить вопросов: {n} — примите или отклоните их, тогда онтологию можно записать." :de "Noch offene Fragen: {n} — übernehmen oder verwerfen Sie sie, dann lässt sich die Ontologie festlegen." :en "Questions still to decide: {n} — accept or discard them, then the ontology can be written."}
   :chat/compose-profile {:ru "Сохранить онтологию" :de "Ontologie festlegen" :en "Write the ontology"}
   :chat/onto-accept-first {:ru "Сначала примите хотя бы один вопрос." :de "Nehmen Sie zuerst mindestens eine Frage an." :en "Accept at least one question first."}
   :chat/onto-no-graph {:ru "У этой беседы нет графа: начните её заново — граф появится с первым вашим ответом." :de "Zu diesem Gespräch gehört kein Graph: Beginnen Sie es neu — der Graph entsteht mit Ihrer ersten Antwort." :en "This conversation has no graph: start it again — the graph is made with your first answer."}
   :chat/onto-problems {:ru "Онтология пока не сходится: " :de "Die Ontologie geht noch nicht auf: " :en "The ontology does not hold together yet: "}
   :chat/onto-done {:ru "Онтология «{title}» создана: типов узлов — {t}, связей — {r}, вопросов к графу — {q}. Граф теперь на ней; ваши ответы читаю как его содержимое — узлы и связи придут карточками." :de "Ontologie „{title}“ angelegt: {t} {t|Knotentyp|Knotentypen}, {r} {r|Verknüpfung|Verknüpfungen}, {q} {q|Frage|Fragen} an den Graphen. Der Graph nutzt sie jetzt; Ihre Antworten lese ich als seinen Inhalt — Knoten und Verknüpfungen kommen als Karten." :en "Ontology «{title}» created: {t} node {t|type|types}, {r} {r|link|links}, {q} {q|question|questions} to the graph. The graph now uses it; I'm reading your answers as its content — nodes and links will come as cards."}
   :chat/interview-door {:ru "Построить граф в разговоре" :de "Den Graphen im Gespräch aufbauen" :en "Build the graph by talking"}
   :chat/interview-answers {:ru "Ответы в разговоре" :de "Antworten im Chat" :en "Answers in the chat"}
   ;; --- gaps the competency questions leave (wiki/Profiles.md §CQ) ---
   :chat/gaps-tag {:ru "Пробелы" :de "Lücken" :en "Gaps"}
   :chat/gaps-lead {:ru "Узлов без ответа: {n}, вопросов: {m}. Считает граф, не ИИ-модель; ассистент может поискать ответ в источнике узла или среди существующих узлов." :de "Knoten ohne Antwort: {n}, Fragen: {m}. Der Graph zählt, nicht das KI-Modell; der Assistent kann die Antwort in der Quelle des Knotens oder unter vorhandenen Knoten suchen." :en "Nodes without an answer: {n}, questions: {m}. The graph counts, not the AI model; the assistant can look for the answer in the node's source or among existing nodes."}
   :chat/gaps-more {:ru "…и ещё {n}" :de "…und {n} weitere" :en "…and {n} more"}
   :chat/find-answer {:ru "найти ответ" :de "Antwort suchen" :en "find the answer"}
   :chat/gap-ask {:ru "«{node}»: {q}" :de "„{node}“: {q}" :en "“{node}”: {q}"}
   :chat/gap-found {:ru "Предложение — карточками ниже." :de "Vorschlag — als Karten unten." :en "A proposal — as cards below."}
   :chat/gap-nothing {:ru "Ответа не нашлось: ни в источнике, ни среди существующих узлов." :de "Keine Antwort gefunden: weder in der Quelle noch unter den vorhandenen Knoten." :en "No answer found: neither in the source nor among existing nodes."}
   :chat/probe-ask {:ru "Проверь онтологию графа: на какие вопросы она ещё не может ответить, что описано неверно?" :de "Prüfe die Ontologie des Graphen: welche Fragen kann sie noch nicht beantworten, was ist falsch beschrieben?" :en "Check the graph's ontology: which questions can it not answer yet, what is described wrong?"}
   :chat/probe-pitfalls {:ru "Что ИИ-модель считает ошибками проектирования (ничего не меняется само):" :de "Was das KI-Modell für Entwurfsfehler hält (nichts ändert sich von selbst):" :en "What the AI model sees as design pitfalls (nothing changes by itself):"}
   :chat/cq-new-relation {:ru "новая связь" :de "neue Relation" :en "new relation"}
   :guide/title {:ru "Ассистент"
                 :de "Assistent"
                 :en "Assistant"}
   :guide/mode {:ru "помогает найти курс"
                :de "hilft, einen Kurs zu finden"
                :en "helps you find a course"}
   :guide/lead {:ru "Расскажите, чему хотите научиться, — найду курс среди ваших графов." :de "Sagen Sie, was Sie lernen möchten — ich suche einen Kurs in Ihren Graphen." :en "Tell me what you want to learn — I'll look for a course across your graphs."}
   :guide/placeholder {:ru "Хочу научиться…" :de "Ich möchte lernen…" :en "I want to learn…"}
   :guide/nokey {:ru "Ассистент работает с вашим ключом модели — задайте его в настройках:"
                 :de "Der Assistent arbeitet mit Ihrem Modellschlüssel — legen Sie ihn in den Einstellungen fest:"
                 :en "The assistant works with your model key — set it in Settings:"}
   :chat/questions-drafted {:ru "Составлено вопросов: {n} (ещё {bad} пришли неполными и не показаны). Примите подходящие." :de "{n} {n|Frage|Fragen} entworfen (weitere {bad} kamen unvollständig und werden nicht gezeigt). Nehmen Sie die passenden an." :en "{n} {n|question|questions} drafted ({bad} more came back incomplete and {bad|is|are} not shown). Accept the ones that fit."}
   :chat/question-draft-tag {:ru "Вопрос" :de "Frage" :en "Question"}
   :chat/build-tag {:ru "Ваш курс" :de "Ihr Kurs" :en "Your course"}
   :chat/build-lead {:ru "Цель: «{goal}». Примите темы и материалы выше, потом — следующий шаг." :de "Ziel: „{goal}“. Nehmen Sie die Themen und Materialien oben an, dann den nächsten Schritt." :en "Goal: “{goal}”. Accept the topics and material above, then the next step."}
   :chat/build-questions {:ru "Составить проверочные вопросы для тем: {n}" :de "Prüffragen für {n} {n|Thema|Themen} entwerfen" :en "Draft check questions for {n} {n|topic|topics}"}
   :chat/build-course {:ru "Собрать курс из готовых тем ({n}) и начать" :de "Kurs aus {n} {n|fertigen Thema|fertigen Themen} bauen und starten" :en "Build the course from {n} ready {n|topic|topics} and start"}
   :chat/build-accept-first {:ru "Сначала примите хотя бы одну тему с материалом." :de "Nehmen Sie zuerst mindestens ein Thema mit Material an." :en "First accept at least one topic with material."}
   :chat/build-default-title {:ru "Мой курс" :de "Mein Kurs" :en "My course"}
   :guide/action-build {:ru "Собрать курс «{goal}» из своего материала" :de "Kurs „{goal}“ aus eigenem Material bauen" :en "Build “{goal}” from your own material"}
   :guide/building {:ru "Это ваш личный граф «{goal}». Ассистент читает материал — примите темы, затем шаг «Ваш курс»." :de "Das ist Ihr eigener Graph „{goal}“. Der Assistent liest das Material — nehmen Sie die Themen an, dann den Schritt „Ihr Kurs“." :en "This is your own graph “{goal}”. The assistant is reading the material — accept the topics, then the «Your course» step."}
   :chat/mode-course {:ru "режим курса" :de "Kursmodus" :en "course mode"}
   :chat/claim-refused {:ru "В этой беседе есть неразобранные предложения для графа «{title}». Сначала разберите их («Открыть граф») или начните новую беседу (✎)." :de "Dieser Chat enthält offene Vorschläge für den Graphen „{title}“. Bearbeiten Sie sie zuerst („Graph öffnen“) oder beginnen Sie einen neuen Chat (✎)." :en "This chat holds undecided proposals for the graph “{title}”. Review them first (“Open graph”) or start a new chat (✎)."}
   :chat/file-unsupported {:ru "этот формат не читается — подойдут PDF, Word (.docx), веб-страница (.html), .md или .txt; старый .doc сохраните как .docx" :de "dieses Format ist nicht lesbar — es gehen PDF, Word (.docx), Webseite (.html), .md oder .txt; ein altes .doc bitte als .docx speichern" :en "this format can't be read — PDF, Word (.docx), a web page (.html), .md or .txt will do; save an old .doc as .docx"}
   :chat/docx-broken {:ru "файл Word повреждён или это не .docx — откройте его и сохраните заново" :de "die Word-Datei ist beschädigt oder kein .docx — bitte öffnen und neu speichern" :en "the Word file is damaged or not a .docx — open it and save it again"}
   :chat/busy-wait {:ru "Подождите, пока закончится текущий шаг." :de "Warten Sie, bis der aktuelle Schritt fertig ist." :en "Wait for the current step to finish."}
   :chat/reversion-next {:ru "«{title}» устарела. Дальше: примите материал из новой версии, затем снимите старый материал этой темы — иначе тема так и останется устаревшей." :de "„{title}“ ist veraltet. Als Nächstes: Material aus der neuen Version annehmen, dann das alte Material dieses Themas zurückstufen — sonst bleibt das Thema veraltet." :en "“{title}” is stale. Next: accept the new version's material, then demote the old material on this topic — or the topic stays stale."}
   :chat/step-questions {:ru "составляю вопросы" :de "entwerfe Fragen" :en "drafting questions"}
   :chat/question-topic-gone {:ru "Темы этого вопроса больше нет в графе — вопрос не добавлен." :de "Das Thema dieser Frage gibt es im Graphen nicht mehr — die Frage wurde nicht hinzugefügt." :en "This question's topic is no longer in the graph — the question was not added."}
   :guide/build-empty {:ru "В файле «{name}» нет текста — курс не из чего собрать. Ничего не создано." :de "Die Datei „{name}“ enthält keinen Text — daraus lässt sich kein Kurs bauen. Nichts wurde angelegt." :en "The file “{name}” has no text — there is nothing to build a course from. Nothing was created."}
   ;; slash commands and «@» mentions in the composer
   :chat/cmd-new {:ru "Новый разговор (этот останется среди прошлых)" :de "Neuer Chat (dieser bleibt bei den früheren)" :en "New chat (this one stays among past ones)"}
   :chat/cmd-sessions {:ru "Прошлые разговоры: найти и открыть" :de "Frühere Chats: finden und öffnen" :en "Past chats: find and reopen"}
   :chat/cmd-stop {:ru "Остановить чтение документа" :de "Lesen des Dokuments anhalten" :en "Stop reading the document"}
   :chat/cmd-attach {:ru "Приложить файл" :de "Datei anhängen" :en "Attach a file"}
   :chat/cmd-find {:ru "Вид на карте: что нашлось по словам" :de "Ansicht auf der Karte: was zu den Wörtern gefunden wird" :en "A view on the map: what matches the words"}
   :chat/cmd-views {:ru "Сохранённые виды этого графа" :de "Gespeicherte Ansichten dieses Graphen" :en "This graph's saved views"}
   :chat/cmd-view {:ru "Открыть сохранённый вид" :de "Gespeicherte Ansicht öffnen" :en "Open a saved view"}
   :chat/cmd-save {:ru "Сохранить вид, который на карте" :de "Die Ansicht auf der Karte speichern" :en "Save the view on the map"}
   :chat/cmd-home {:ru "Убрать вид — вся карта" :de "Ansicht verlassen — die ganze Karte" :en "Leave the view — the whole map"}
   :chat/cmd-back {:ru "Шаг назад по виду" :de "Einen Schritt zurück in der Ansicht" :en "One step back in the view"}
   :chat/cmd-graph {:ru "Открыть граф по названию" :de "Graph nach Titel öffnen" :en "Open a graph by its title"}
   :chat/cmd-graphs {:ru "Страница графов" :de "Seite der Graphen" :en "The Graphs page"}
   :chat/cmd-interview {:ru "Построить онтологию в разговоре" :de "Die Ontologie im Gespräch aufbauen" :en "Build the ontology by talking"}
   :chat/cmd-compact {:ru "Сжать разговор сейчас: раннее — в краткое содержание" :de "Das Gespräch jetzt verdichten: das Frühere als Zusammenfassung" :en "Compact the conversation now: the earlier part into a summary"}
   :chat/cmd-compact-nothing {:ru "Сжимать пока нечего: разговор короткий." :de "Noch nichts zu verdichten: das Gespräch ist kurz." :en "Nothing to compact yet: the conversation is short."}
   :chat/ctx-summarized {:ru "Ранний разговор сжат в краткое содержание" :de "Früheres Gespräch zusammengefasst" :en "Earlier conversation summarized"}
   :chat/ctx-dropped {:ru "Ранний разговор больше не передаётся ассистенту" :de "Das frühere Gespräch geht nicht mehr an den Assistenten" :en "Earlier conversation no longer sent to the assistant"}
   :chat/ctx-meter-title {:ru "Разговор, который получит ассистент со следующим сообщением: около {n} из {budget} (единиц текста). После {at}% раннее сжимается в краткое содержание." :de "Das Gespräch, das der Assistent mit der nächsten Nachricht erhält: etwa {n} von {budget} (Texteinheiten). Ab {at}% wird das Frühere zusammengefasst." :en "The conversation the assistant gets with the next message: about {n} of {budget} (units of text). Past {at}% the earlier part is summarized."}
   :chat/cmd-budget {:ru "Расход дневного лимита ассистента" :de "Verbrauch des Tageslimits des Assistenten" :en "Today's use of the assistant's daily limit"}
   :chat/cmd-model {:ru "ИИ-модель для этого разговора" :de "KI-Modell für dieses Gespräch" :en "The AI model for this conversation"}
   :chat/arg-model {:ru "ИИ-модель или default" :de "KI-Modell oder default" :en "AI model or default"}
   :chat/model-set {:ru "ИИ-модель для этого разговора: {model}" :de "KI-Modell für dieses Gespräch: {model}" :en "AI model for this conversation: {model}"}
   :chat/model-auto-set {:ru "ИИ-модель для этого разговора: автоматически, по задаче" :de "KI-Modell für dieses Gespräch: automatisch, je Aufgabe" :en "AI model for this conversation: automatic, per task"}
   :chat/model-gone {:ru "ИИ-модель {model} больше не предлагается — этот разговор снова на автоматическом выборе (по задаче)." :de "Das KI-Modell {model} wird nicht mehr angeboten — dieses Gespräch läuft wieder automatisch (je Aufgabe)." :en "The AI model {model} is no longer offered — this conversation is back on automatic (per task)."}
   :chat/model-none {:ru "Нет одной ИИ-модели под «{q}» — /model покажет все." :de "Kein einzelnes KI-Modell passt zu „{q}“ — /model zeigt alle." :en "No single AI model matches «{q}» — /model shows them all."}
   :chat/model-this {:ru "ИИ-модель этого разговора — выбрать другую" :de "KI-Modell dieses Gesprächs — ein anderes wählen" :en "This conversation's AI model — choose another"}
   :chat/cmd-help {:ru "Действия" :de "Befehle" :en "The commands"}
   :chat/arg-words {:ru "слова" :de "Wörter" :en "words"}
   :chat/arg-name {:ru "название" :de "Titel" :en "title"}
   :chat/cmd-unknown {:ru "Нет действия {cmd}. Введите /, чтобы увидеть действия." :de "Keinen Befehl {cmd}. Geben Sie / ein, um die Befehle zu sehen." :en "No command {cmd}. Type / to see the commands."}
   :chat/cmd-not-now {:ru "Действие {cmd} сейчас ни к чему не применимо." :de "Der Befehl {cmd} passt gerade auf nichts." :en "The command {cmd} has nothing to act on right now."}
   :chat/cmd-find-need {:ru "Скажите, что найти: {cmd} склад" :de "Sagen Sie, was gesucht wird: {cmd} Lager" :en "Say what to find: {cmd} warehouse"}
   :chat/cmd-view-need {:ru "Назовите вид: {cmd} Мой вид" :de "Nennen Sie die Ansicht: {cmd} Meine Ansicht" :en "Name the view: {cmd} My view"}
   :chat/cmd-save-need {:ru "Назовите вид: {cmd} Мой вид" :de "Nennen Sie die Ansicht: {cmd} Meine Ansicht" :en "Name the view: {cmd} My view"}
   :chat/cmd-graph-need {:ru "Назовите граф: {cmd} Склад" :de "Nennen Sie den Graphen: {cmd} Lager" :en "Name the graph: {cmd} Warehouse"}
   :chat/cmd-ontology-need {:ru "Назовите онтологию: {cmd} Склад" :de "Nennen Sie die Ontologie: {cmd} Lager" :en "Name the ontology: {cmd} Warehouse"}
   :chat/cmd-help-head {:ru "Действия — выполняются здесь, без ИИ-модели и не тратя дневной лимит ассистента:" :de "Befehle — laufen hier, ohne KI-Modell und ohne das Tageslimit des Assistenten:" :en "Commands — run here, with no AI model and none of the assistant's daily limit:"}
   :chat/cmd-budget-line {:ru "Сегодня ассистент использовал {used} из {budget} (единиц текста), осталось {left}." :de "Heute hat der Assistent {used} von {budget} verbraucht (Texteinheiten), übrig {left}." :en "Today the assistant used {used} of {budget} (units of text), {left} left."}
   :chat/cmd-views-head {:ru "Сохранённые виды (открыть: /view название):" :de "Gespeicherte Ansichten (öffnen: /view Titel):" :en "Saved views (open one: /view title):"}
   :chat/cmd-no-view {:ru "Нет сохранённого вида «{name}»." :de "Keine gespeicherte Ansicht „{name}“." :en "No saved view «{name}»."}
   :chat/cmd-no-graph {:ru "Нет графа «{name}»." :de "Kein Graph „{name}“." :en "No graph «{name}»."}
   :chat/cmd-graph-opened {:ru "Открыт граф «{title}»." :de "Graph „{title}“ geöffnet." :en "Graph «{title}» open."}
   :chat/cmd-graph-open {:ru "открыт" :de "offen" :en "open"}
   :chat/cmd-no-session {:ru "Нет прошлого разговора «{name}»." :de "Kein früherer Chat „{name}“." :en "No past chat «{name}»."}
   :chat/cmd-sessions-head {:ru "Прошлые разговоры (открыть: /sessions название):" :de "Frühere Chats (öffnen: /sessions Titel):" :en "Past chats (reopen one: /sessions title):"}
   :chat/cmd-sessions-none {:ru "Прошлых разговоров нет." :de "Keine früheren Chats." :en "No past chats."}
   :chat/cmd-found {:ru "На карте — что нашлось по «{q}»: {n}." :de "Auf der Karte — was zu „{q}“ gefunden wurde: {n}." :en "On the map — what matches «{q}»: {n}."}
   :chat/complete-label {:ru "Подсказки" :de "Vorschläge" :en "Suggestions"}
   ;; cards that carry their own event (changesets, edits from the chat)
   :chat/item-tag {:ru "вопрос" :de "Frage" :en "question"}
   :chat/change-tag {:ru "изменение" :de "Änderung" :en "edit"}
   :chat/remove-tag {:ru "удаление" :de "Entfernung" :en "removal"}
   :chat/other-tag {:ru "событие" :de "Ereignis" :en "event"}
   :chat/change-patch {:ru " · правка" :de " · Korrektur" :en " · patch"}
   :chat/change-material {:ru " · по существу" :de " · wesentlich" :en " · material"}
   :chat/apply {:ru "Применить" :de "Anwenden" :en "Apply"}
   :guide/build-unreadable {:ru "Не смог прочитать «{name}»: {error}. Ничего не создано." :de "„{name}“ konnte nicht gelesen werden: {error}. Nichts wurde angelegt." :en "Could not read “{name}”: {error}. Nothing was created."}
   :chat/filter-tag {:ru "фильтр" :de "Filter" :en "filter"}
   :chat/tile-tag {:ru "плитка для Главной" :de "Kachel für die Startseite" :en "tile for Home"}
   :chat/tile-added {:ru "Плитка «{title}» на Главной." :de "Kachel „{title}“ liegt auf der Startseite." :en "Tile «{title}» is on your Home."}
   :chat/filter-saved {:ru "Фильтр «{title}» сохранён — он под кнопкой фильтра на карте." :de "Filter „{title}“ gespeichert — er liegt unter der Filter-Schaltfläche der Karte." :en "Filter «{title}» saved — it is under the map's Filter button."}})
