"""Course «Loretile for your team», part 4 «Courses»: composing and publishing
a course (use-learning), and taking one — the learner's side
(use-course-learners). Content for build_courses.py; ru, de, en written
natively."""
from build_courses import sc

def P(*paras):
    """An explanation's paragraphs, one blank line apart."""
    return "\n\n".join(paras)


p = P


def L(*lines):
    """Numbered steps, one per line."""
    return "\n".join(lines)


TOPICS = [
    # ------------------------------------------------------------------ 1
    dict(
        id="use-learning",
        kind=":procedure",
        requires=["use-first-visit"],
        source="src-readme",
        title={"ru": "Собрать и опубликовать курс", "de": "Einen Kurs zusammenstellen und veröffentlichen",
               "en": "Composing and publishing a course"},
        definition={
            "ru": "Курс — это цели: темы графа и уровень, до которого их нужно знать. Его собирают на любом графе с "
                  "узлами и публикуют, когда у каждой цели есть 1 материал и 3 вопроса её уровня.",
            "de": "Ein Kurs besteht aus Zielen: Themen des Graphen und dem Niveau, auf dem man sie können soll. Er "
                  "entsteht auf jedem Graphen mit Knoten und wird veröffentlicht, sobald jedes Ziel 1 Material und "
                  "3 Fragen auf seinem Niveau hat.",
            "en": "A course is a set of targets: topics of the graph and the level to know them at. It is composed on "
                  "any graph with nodes and published once every target has 1 material and 3 questions at its level.",
        },
        explain={
            "ru": "Курс собирают на любом графе с узлами, кроме самой онтологии; общий демо-граф менять нельзя — сначала "
                  "«Дублировать…» → «Создать», и курс собирайте в своём графе. Этот курс собран так же — в онтологии «Обучение»."
                  "\n\n"
                  "1. Откройте «Новый курс»: в меню (☰), в палитре (Ctrl+K) или кнопкой «Курс» на панели у карты.\n"
                  "2. Впишите «Название курса», задайте «Порог сдачи, %» (по умолчанию 80) и «Язык»: курс показывает "
                  "учащимся только материал и вопросы на своём языке.\n"
                  "3. «Порядок»: «по связи «требует» — сначала то, без чего не обойтись» или «без порядка — темы в "
                  "любом порядке». «Части»: «группировать по связи «…»» — тогда цели стоят под названиями своих частей — "
                  "или «без частей».\n"
                  "4. Цели: в списке «Цели курса — тема и уровень» отметьте темы и выберите уровень — «новичок», "
                  "«практик» или «профессионал». Можно и попросить ассистента прямо в форме: «Опишите курс: для кого, о "
                  "чём, сколько времени…» → «Подобрать цели». Он предложит карточки «цель · практик» с кнопками «В курс» "
                  "и «Нет».\n"
                  "5. Смотрите на значок у каждой цели: «готова», «1/3» (вопросов её уровня из трёх нужных) или «нет "
                  "материала». Материал и вопросы добавляются в окне узла: «Добавить материал», «Добавить вопрос».\n"
                  "6. «Опубликовать курс» → «Курс «…» опубликован». Открывается панель курса: «Пройти курс» — "
                  "пройти его самому, и «Издать обновление (N)». У графа появляется переключатель «Автор» / «Учиться»."
                  "\n\n"
                  "==Опубликовать можно, только когда у каждой цели есть 1 материал и 3 вопроса её уровня.== Иначе "
                  "форма называет правило и счёт: «Нельзя издать: каждой цели нужны 1 материал и 3 вопроса её уровня. "
                  "«…» — нужно: 1 материал и 3 вопроса уровня «практик» — есть: 1 материал, 1 вопрос.»"
                  "\n\n"
                  "Темы, которых требуют цели, курс с порядком возьмёт сам: «план захватит ещё нужные заранее темы». На "
                  "панели курса они стоят под «Нужные заранее темы вне курса (N)»: «Попадут в план учащегося, но не в "
                  "экзамен.»"
                  "\n\n"
                  "Осторожно: опубликованный курс — снимок. Правки его тем после публикации считаются в «Издать "
                  "обновление (N)», а под кнопкой написано, что изменилось: «Что изменилось: правки тем курса (2), "
                  "порядок или части курса». Пока они не изданы, учащиеся видят прежнюю версию.",
            "de": "Ein Kurs entsteht auf jedem Graphen mit Knoten, nur nicht auf der Ontologie selbst; einen "
                  "gemeinsamen Demo-Graphen kann man nicht ändern — erst «Duplizieren…» → «Erstellen», dann den Kurs im "
                  "eigenen Graphen bauen. Dieser Kurs ist genauso gebaut — "
                  "in der Ontologie «Lernen»."
                  "\n\n"
                  "1. Öffnen Sie «Neuer Kurs»: im Menü (☰), in der Palette (Strg+K) oder mit der Schaltfläche «Kurs» in "
                  "der Leiste an der Karte.\n"
                  "2. Tragen Sie den «Kursname» ein, setzen Sie die «Bestehensschwelle, %» (voreingestellt 80) und die "
                  "«Sprache»: der Kurs zeigt Lernenden nur Material und Fragen in seiner Sprache.\n"
                  "3. «Reihenfolge»: „nach „setzt voraus“ — zuerst das Unverzichtbare“ oder „ohne Reihenfolge — Themen "
                  "in beliebiger Folge“. «Teile»: „nach „…“ gruppieren“ — dann stehen die Ziele unter den Titeln ihrer "
                  "Teile — oder „ohne Teile“.\n"
                  "4. Ziele: Haken Sie in der Liste «Kursziele — Thema und Niveau» Themen an und wählen Sie das "
                  "Niveau — «Einsteiger», «Fortgeschritten» oder «Profi». Sie können auch den Assistenten direkt im "
                  "Formular bitten: «Beschreiben Sie den Kurs: für wen, worüber, wie viel Zeit…» → «Ziele vorschlagen». "
                  "Er schlägt Karten «Ziel · Fortgeschritten» mit «In den Kurs» und «Nein» vor.\n"
                  "5. Achten Sie auf das Abzeichen jedes Ziels: «bereit», «1/3» (Fragen auf seinem Niveau von drei "
                  "nötigen) oder «kein Material». Material und Fragen fügen Sie im Fenster des Knotens hinzu: «Material "
                  "hinzufügen», «Frage hinzufügen».\n"
                  "6. «Kurs veröffentlichen» → «Kurs „…“ veröffentlicht». Das Kursfenster öffnet sich: «Kurs absolvieren» "
                  "— selbst durchgehen — und «Update veröffentlichen (N)». Der Graph bekommt den Umschalter «Autor» / "
                  "«Lernen»."
                  "\n\n"
                  "==Veröffentlichen lässt sich ein Kurs erst, wenn jedes Ziel 1 Material und 3 Fragen auf seinem "
                  "Niveau hat.== Sonst nennt das Formular die Regel und den Stand: «Nicht veröffentlichbar: jedes Ziel "
                  "braucht 1 Material und 3 Fragen auf seinem Niveau. „…“ — nötig: 1 Material und 3 Fragen auf Niveau "
                  "„Fortgeschritten“ — vorhanden: 1 Material, 1 Frage.»"
                  "\n\n"
                  "Themen, die die Ziele voraussetzen, nimmt ein Kurs mit Reihenfolge von selbst mit: «der Plan erfasst "
                  "zusätzlich vorausgesetzte Themen». Im Kursfenster stehen sie unter «Vorausgesetzte Themen außerhalb "
                  "des Kurses (N)»: «Landen im Lernplan, aber nicht in der Prüfung.»"
                  "\n\n"
                  "Achtung: Ein veröffentlichter Kurs ist ein Schnappschuss. Änderungen an seinen Themen danach zählen in "
                  "«Update veröffentlichen (N)», und darunter steht, was sich geändert hat: «Was sich geändert hat: "
                  "Änderungen an den Themen des Kurses (2), Reihenfolge oder Teile des Kurses». Bis sie erscheinen, sehen "
                  "Lernende die alte Fassung.",
            "en": "A course is composed on any graph with nodes, just not on the ontology itself; a shared demo graph cannot be "
                  "changed — first “Duplicate…” → “Create”, then compose the course in your own graph. This very course was built the same way — in the “Learning” ontology."
                  "\n\n"
                  "1. Open “New course”: in the menu (☰), in the palette (Ctrl+K), or with the “Course” button in the "
                  "bar by the map.\n"
                  "2. Type the “Course name”, set the “Pass threshold, %” (80 by default) and the “Language”: the course "
                  "shows learners only material and questions in its own language.\n"
                  "3. “Order”: “by «requires» — what is needed first comes first” or “no order — topics in any order”. "
                  "“Parts”: “group by «…»” — then the targets stand under the titles of their parts — or “no parts”.\n"
                  "4. Targets: in the list “Course goals — topic and level” tick topics and pick a level — “novice”, "
                  "“apprentice” or “professional”. You can also ask the assistant right in the form: “Describe the "
                  "course: for whom, about what, how much time…” → “Suggest targets”. It proposes cards “target · "
                  "apprentice” with “Add to course” and “No”.\n"
                  "5. Watch each target's badge: “ready”, “1/3” (questions at its level out of the three needed) or “no "
                  "material”. Material and questions are added in the node's window: “Add material”, “Add question”.\n"
                  "6. “Publish course” → “Course “…” published”. The course panel opens: “Take the course” — take it "
                  "yourself — and “Publish update (N)”. The graph gets the “Author” / “Learn” switch."
                  "\n\n"
                  "==A course can be published only once every target has 1 material and 3 questions at its level.== "
                  "Until then the form states the rule and the count: “Cannot publish: every target needs 1 material and "
                  "3 questions at its level. «…» — needs 1 material and 3 questions at level «apprentice» — has: "
                  "1 material, 1 question.”"
                  "\n\n"
                  "Topics the targets require come along by themselves when the course has an order: “the plan also "
                  "pulls in topics needed first”. On the course panel they sit under “Topics needed first, outside the "
                  "course (N)”: “These land in the learner's plan but not in the exam.”"
                  "\n\n"
                  "Pitfall: a published course is a snapshot. Edits to its topics afterwards are counted in “Publish "
                  "update (N)”, and under it you read what changed: “What changed: edits to the course's topics (2), the "
                  "course's order or parts”. Until they are released, learners see the previous version.",
        },
        example={
            "ru": "Ваш граф — дубликат «Платформы — продакшен» («Дублировать…» → «Создать»). Нужен курс для новых дежурных платёжной команды.\n"
                  "1. «Новый курс» → «Дежурство в платёжной команде», порог 80, язык русский; «Порядок» — «без порядка "
                  "— темы в любом порядке».\n"
                  "2. Ассистенту в форме: «Для новых дежурных: что куда звонит, где лежат деньги». Три карточки: "
                  "Платёжный сервис, Скоринг мошенничества, База платежей — «В курс» на каждой.\n"
                  "3. У всех трёх значок «нет материала». Открываете Платёжный сервис: «Добавить материал» — как он "
                  "проводит и возвращает платежи; «Добавить вопрос» трижды. Значок стал «готова». Так же с двумя "
                  "другими.\n"
                  "4. «Опубликовать курс» → «Курс «Дежурство в платёжной команде» опубликован». Наверху появился "
                  "переключатель «Автор» / «Учиться».\n"
                  "5. Через неделю вы уточнили материал Скоринга мошенничества: на панели «Издать обновление (1)». "
                  "Нажимаете — новые учащиеся получают уточнённый материал.",
            "de": "Ihr eigener Graph — ein Duplikat von «Plattform — Produktion» («Duplizieren…» → «Erstellen»). Gebraucht wird ein Kurs für neue Bereitschaften des "
                  "Payments-Teams.\n"
                  "1. «Neuer Kurs» → „Bereitschaft im Payments-Team“, Schwelle 80, Sprache Deutsch; «Reihenfolge» — "
                  "„ohne Reihenfolge — Themen in beliebiger Folge“.\n"
                  "2. Dem Assistenten im Formular: „Für neue Bereitschaften: wer wen aufruft, wo das Geld liegt“. Drei "
                  "Karten: Zahlungsdienst, Betrugsbewertung, Zahlungsdatenbank — auf jeder «In den Kurs».\n"
                  "3. Alle drei tragen «kein Material». Sie öffnen den Zahlungsdienst: «Material hinzufügen» — wie er "
                  "Zahlungen bucht und erstattet; dreimal «Frage hinzufügen». Das Abzeichen wird «bereit». Ebenso bei "
                  "den beiden anderen.\n"
                  "4. «Kurs veröffentlichen» → «Kurs „Bereitschaft im Payments-Team“ veröffentlicht». Oben erscheint der "
                  "Umschalter «Autor» / «Lernen».\n"
                  "5. Eine Woche später präzisieren Sie das Material der Betrugsbewertung: im Kursfenster steht «Update "
                  "veröffentlichen (1)». Ein Klick — neue Lernende bekommen das präzisierte Material.",
            "en": "Your own graph, a duplicate of “Platform — production” (“Duplicate…” → “Create”). You need a course for the payments team's new on-call "
                  "people.\n"
                  "1. “New course” → “On call for payments”, threshold 80, language English; “Order” — “no order — "
                  "topics in any order”.\n"
                  "2. To the assistant in the form: “For new on-call people: what calls what, where the money is”. Three "
                  "cards: Payment service, Fraud scoring, Payments database — “Add to course” on each.\n"
                  "3. All three show “no material”. You open Payment service: “Add material” — how it captures and "
                  "refunds payments; “Add question” three times. The badge turns “ready”. The same with the other two.\n"
                  "4. “Publish course” → “Course “On call for payments” published”. The “Author” / “Learn” switch "
                  "appears at the top.\n"
                  "5. A week later you sharpen Fraud scoring's material: the panel shows “Publish update (1)”. One press "
                  "— new learners get the sharper material.",
        },
        items=[
            sc(ru=("Вы отметили цель уровня «практик»; у неё 1 материал и 1 вопрос этого уровня. «Опубликовать курс» не "
                   "срабатывает. Почему?",
                   ["Курс публикуют только в онтологии «Обучение»",
                    "Каждой цели нужны 1 материал и 3 вопроса её уровня, а вопрос пока один",
                    "Сначала нужно выбрать «Части»",
                    "Порог сдачи должен быть ниже 80 %"], 1),
               de=("Sie haben ein Ziel auf Niveau «Fortgeschritten» angehakt; es hat 1 Material und 1 Frage auf diesem "
                   "Niveau. «Kurs veröffentlichen» geht nicht. Warum?",
                   ["Kurse lassen sich nur in der Ontologie «Lernen» veröffentlichen",
                    "Jedes Ziel braucht 1 Material und 3 Fragen auf seinem Niveau, und es gibt erst eine Frage",
                    "Zuerst müssen «Teile» gewählt werden",
                    "Die Bestehensschwelle muss unter 80 % liegen"], 1),
               en=("You ticked a target at level “apprentice”; it has 1 material and 1 question at that level. “Publish "
                   "course” does nothing. Why?",
                   ["Courses can be published only in the “Learning” ontology",
                    "Every target needs 1 material and 3 questions at its level, and there is only one question so far",
                    "You must choose “Parts” first",
                    "The pass threshold must be below 80 %"], 1)),
            sc(ru=("Курс опубликован. Вы поправили материал двух его тем. Что видят учащиеся?",
                   ["Правки сразу, как только вы их сохранили",
                    "Прежнюю версию, пока вы не нажмёте «Издать обновление (2)»",
                    "Ничего: курс снят с публикации до повторной проверки",
                    "Только правки, которые одобрил второй автор"], 1),
               de=("Der Kurs ist veröffentlicht. Sie ändern das Material zweier seiner Themen. Was sehen Lernende?",
                   ["Die Änderungen sofort, sobald Sie sie gespeichert haben",
                    "Die alte Fassung, bis Sie «Update veröffentlichen (2)» drücken",
                    "Nichts: der Kurs ist bis zur erneuten Prüfung zurückgezogen",
                    "Nur Änderungen, die eine zweite Autorin freigegeben hat"], 1),
               en=("The course is published. You edit the material of two of its topics. What do learners see?",
                   ["The edits at once, as soon as you saved them",
                    "The previous version, until you press “Publish update (2)”",
                    "Nothing: the course is withdrawn until it is checked again",
                    "Only edits a second author approved"], 1)),
            sc(ru=("Курс упорядочен «по связи «требует»». Цель «Группировка» требует тему «Выборка», которую вы не "
                   "отметили целью. Что с «Выборкой»?",
                   ["Курс не опубликуется, пока вы её не отметите",
                    "Она станет ещё одной целью итоговой проверки",
                    "Она попадёт в план учащегося как нужная заранее, но не в экзамен",
                    "Её не будет нигде в курсе"], 2),
               de=("Der Kurs ist „nach „setzt voraus““ geordnet. Das Ziel „Gruppierung“ setzt das Thema „Abfrage“ "
                   "voraus, das Sie nicht als Ziel angehakt haben. Was ist mit „Abfrage“?",
                   ["Der Kurs lässt sich nicht veröffentlichen, bis Sie es anhaken",
                    "Es wird ein weiteres Ziel der Abschlussprüfung",
                    "Es landet als vorausgesetztes Thema im Lernplan, aber nicht in der Prüfung",
                    "Es kommt im Kurs nirgends vor"], 2),
               en=("The course is ordered “by «requires»”. The target “Grouping” requires the topic “Selecting”, which "
                   "you did not tick as a target. What about “Selecting”?",
                   ["The course will not publish until you tick it",
                    "It becomes one more target of the final check",
                    "It lands in the learner's plan as needed first, but not in the exam",
                    "It is nowhere in the course"], 2)),
        ],
    ),
    # ------------------------------------------------------------------ 2
    dict(
        id="use-course-learners",
        kind=":procedure",
        requires=["use-learning"],
        source="src-readme",
        title={"ru": "Пройти курс: сторона учащегося", "de": "Einen Kurs durchgehen: die Seite der Lernenden",
               "en": "Taking a course: the learner's side"},
        definition={
            "ru": "Учащийся проходит курс лентой: короткая диагностика (или сразу с начала), план из пробелов, темы с "
                  "материалом и проверкой, итоговая проверка. Ответы и прогресс видит только он сам.",
            "de": "Lernende gehen einen Kurs als Feed durch: eine kurze Diagnose (oder gleich von vorn), ein Plan aus den "
                  "Lücken, Themen mit Material und Prüfung, die Abschlussprüfung. Antworten und Fortschritt sehen nur sie "
                  "selbst.",
            "en": "A learner takes a course as a feed: a short diagnostic (or straight from the start), a plan of the "
                  "gaps, topics with material and a check, the final check. Answers and progress are seen by the "
                  "learner alone.",
        },
        explain={
            "ru": "Курсы проходят на странице «Курсы»: переключатель «Автор» / «Учиться» наверху (он есть у графа, в "
                  "котором есть курс), пункт «Курсы» в меню (☰) или палитра. На странице — карточки курсов всех графов "
                  "и «Поиск по курсам и темам»."
                  "\n\n"
                  "1. На карточке курса — «Начать» («Продолжить», если уже начали; «Открыть результат» и «Пройти "
                  "заново», если сдали). Откроется стартовая страница: «Что в курсе» — цели с уровнями, по частям, если "
                  "курс разбит на части.\n"
                  "2. Выберите, как начать. «Сначала проверить, что я знаю» — под кнопкой «Диагностика — вопросов не "
                  "больше N, по одному на тему; обычно несколько минут.» Или «Тема для меня новая — начать с начала»: "
                  "«Без проверки: все темы по порядку, в конце — итоговая проверка.»\n"
                  "3. Диагностика — без подсказок и без обратной связи; вопросы разложены по всему курсу. Не знаете — "
                  "«Этого я пока не знаю». Хватит — «Остановить проверку и начать учиться»: отвеченное засчитано, "
                  "остальное — в плане. После трёх промахов подряд появится вопрос «Похоже, тема для вас новая — начать "
                  "учиться с самого начала?»\n"
                  "4. План: «Ваш курс: N из M тем» — только пробелы. Под заголовком — что засчитано без учёбы: «Уже "
                  "знаете: …» и «Не спрашивали — вы ответили на тему сложнее, которая их требует: … Считаем знакомыми, "
                  "но не проверенными.» Тема, о которой не спросили и которую ничто не подтвердило, остаётся в плане. "
                  "Кнопка «Учиться» ведёт к первой теме.\n"
                  "5. Тема: название, определение и материал; у материала может быть «Объяснить проще» и пример с "
                  "пометкой «пример к материалу выше». Дальше «Готовы? Два верных ответа подряд закрывают тему.» и "
                  "«Проверить себя». Пока вопрос открыт, ассистент выключен; между вопросами его можно спросить — он "
                  "объяснит иначе, но ответы на проверку не выдаёт.\n"
                  "6. Итоговая проверка: «По одному вопросу на каждую цель курса, без подсказок. Порог — N%.» "
                  "Ассистент выключен. Итог — «Сдано» или «Пока не сдано», счёт «… из … верно — …% при пороге …%» и "
                  "«Разбор ошибок». Не сдано — «Раунд 2: закрыть пробелы»: только то, что не сошлось."
                  "\n\n"
                  "==Ответы и прогресс — только ваши==: в граф они не пишутся, коллеги и автор курса их не видят. Карточка "
                  "курса показывает «закрыто тем: N из M · раунд R» или «сдан с результатом N%»; прошлые попытки — в "
                  "«Прошлые сессии»."
                  "\n\n"
                  "Совет: тема, доказанная в одном курсе графа, засчитывается и в другом курсе того же графа — его "
                  "карточка скажет об этом заранее: «Короче на N тем: вы уже доказали их в другом курсе.»",
            "de": "Kurse geht man auf der Seite «Kurse» durch: der Umschalter «Autor» / «Lernen» oben (ihn hat ein "
                  "Graph, der einen Kurs hat), der Eintrag «Kurse» im Menü (☰) oder die Palette. Auf der Seite stehen "
                  "die Kurskarten aller Graphen und «Kurse und Themen durchsuchen»."
                  "\n\n"
                  "1. Auf der Kurskarte: «Starten» («Fortsetzen», wenn schon begonnen; «Ergebnis öffnen» und «Neu "
                  "beginnen», wenn bestanden). Die Startseite öffnet sich: «Was der Kurs abdeckt» — die Ziele mit ihren "
                  "Niveaus, nach Teilen, wenn der Kurs Teile hat.\n"
                  "2. Wählen Sie, wie Sie beginnen. «Erst prüfen, was ich schon kann» — darunter «Die Diagnose: bis zu "
                  "N Fragen, eine pro Thema; meist ein paar Minuten.» Oder «Das ist neu für mich — von vorn beginnen»: "
                  "«Ohne Prüfung: alle Themen der Reihe nach, am Ende die Abschlussprüfung.»\n"
                  "3. Die Diagnose — ohne Hinweise und ohne Rückmeldung; die Fragen sind über den ganzen Kurs verteilt. "
                  "Sie wissen es nicht — «Das weiß ich noch nicht». Genug — «Prüfung beenden und mit dem Lernen "
                  "beginnen»: Beantwortetes zählt, der Rest steht im Plan. Nach drei Fehlern in Folge erscheint die "
                  "Frage «Das scheint neu für Sie zu sein — mit dem Lernen von vorn beginnen?»\n"
                  "4. Der Plan: «Ihr Kurs: N von M Themen» — nur die Lücken. Darunter, was ohne Lernen zählt: «Sie "
                  "können schon: …» und «Nicht gefragt — Sie haben ein schwierigeres Thema beantwortet, das sie "
                  "voraussetzt: … Wir nehmen sie als bekannt an, geprüft sind sie nicht.» Ein Thema, nach dem nicht "
                  "gefragt wurde und das nichts bestätigt hat, bleibt im Plan. «Lernen» führt zum ersten Thema.\n"
                  "5. Ein Thema: Titel, Definition und Material; das Material kann «Einfacher erklären» und ein Beispiel "
                  "mit dem Vermerk «Beispiel zum Material oben» haben. Danach «Zwei richtige Antworten in Folge "
                  "schließen das Thema.» und «Mich prüfen». Solange eine Frage offen ist, ist der Assistent aus; "
                  "zwischen den Fragen können Sie ihn fragen — er erklärt anders, verrät aber die Prüfungsantworten "
                  "nicht.\n"
                  "6. Die Abschlussprüfung: «Eine Frage pro Kursziel, ohne Hinweise. Schwelle: N%.» Der Assistent ist "
                  "aus. Am Ende «Bestanden» oder «Noch nicht bestanden», der Stand «… von … richtig — …% bei Schwelle "
                  "…%» und die «Fehleranalyse». Nicht bestanden — «Runde 2: Lücken schließen»: nur, was nicht gepasst hat."
                  "\n\n"
                  "==Antworten und Fortschritt gehören nur Ihnen==: Sie werden nicht in den Graphen geschrieben, "
                  "Kollegen und die Kursautorin sehen sie nicht. Die Kurskarte zeigt «N von M Themen geschlossen · "
                  "Runde R» oder «bestanden mit N%»; frühere Versuche stehen unter «Frühere Sitzungen»."
                  "\n\n"
                  "Tipp: Ein Thema, das in einem Kurs des Graphen bewiesen ist, zählt auch in einem anderen Kurs "
                  "desselben Graphen — dessen Karte sagt es vorab: «Um N Themen kürzer: Sie haben sie in einem anderen "
                  "Kurs bereits bewiesen.»",
            "en": "Courses are taken on the “Courses” page: the “Author” / “Learn” switch at the top (a graph with a "
                  "course has it), the “Courses” entry in the menu (☰), or the palette. The page holds the course cards "
                  "of every graph and “Search courses and topics”."
                  "\n\n"
                  "1. On a course card: “Start” (“Continue” once begun; “Open the result” and “Take it again” once "
                  "passed). The start page opens: “What the course covers” — the targets with their levels, by part when "
                  "the course has parts.\n"
                  "2. Choose how to begin. “Check what I know first” — under it “The diagnostic: up to N questions, one "
                  "per topic; usually a few minutes.” Or “I'm new to this — start from the beginning”: “No check first: "
                  "every topic in order, the final check at the end.”\n"
                  "3. The diagnostic — no hints and no feedback; the questions are spread over the whole course. Don't "
                  "know — “I don't know this yet”. Had enough — “Stop the check and start learning”: what you answered "
                  "counts, the rest is in the plan. After three misses in a row you are asked “This looks new to you — "
                  "start learning from the beginning?”\n"
                  "4. The plan: “Your course: N of M topics” — only the gaps. Below it, what counts without study: "
                  "“Already known: …” and “Not asked — you answered a harder topic that requires them: … Assumed known, "
                  "not checked.” A topic nobody asked about and nothing confirmed stays in the plan. “Learn” takes you to "
                  "the first topic.\n"
                  "5. A topic: the title, the definition and the material; material may offer “Explain more simply” and "
                  "an example marked “example of the material above”. Then “Two correct in a row close the topic.” and "
                  "“Check me”. While a question is open the assistant is off; between questions you can ask it — it "
                  "explains another way but never gives away the check.\n"
                  "6. The final check: “One question per course target, no hints. Threshold: N%.” The assistant is off. "
                  "The outcome — “Passed” or “Not passed yet”, the score “… of … correct — …% against a …% threshold” "
                  "and the “Debrief”. Not passed — “Round 2: close the gaps”: only what did not hold."
                  "\n\n"
                  "==Answers and progress are yours alone==: they are not written into the graph, and neither colleagues "
                  "nor the course's author see them. The course card shows “N of M topics closed · round R” or “passed "
                  "with N%”; earlier attempts are under “Past sessions”."
                  "\n\n"
                  "Tip: a topic proven in one course of a graph counts in another course of the same graph too — that "
                  "course's card says so up front: “Shorter by N topics: you already proved them in another course.”",
        },
        example={
            "ru": "Лена из платёжной команды проходит «Дежурство в платёжной команде».\n"
                  "1. «Учиться» → карточка курса → «Начать». На стартовой три цели; «Сначала проверить, что я знаю» — "
                  "«вопросов не больше 3».\n"
                  "2. О Скоринге мошенничества — верно, о Платёжном сервисе — неверно, о Базе платежей — «Этого я пока "
                  "не знаю».\n"
                  "3. План: «Ваш курс: 2 из 3 тем», «Уже знаете: Скоринг мошенничества». «Учиться».\n"
                  "4. Платёжный сервис: материал, «Проверить себя», два верных подряд — «Тема «Платёжный сервис» "
                  "закрыта.» Так же База платежей.\n"
                  "5. Итоговая проверка: 3 из 3 — «Сдано». На карточке курса: «сдан с результатом 100%». Руководитель "
                  "её ответов не видит — только сама Лена.",
            "de": "Lena aus dem Payments-Team geht „Bereitschaft im Payments-Team“ durch.\n"
                  "1. «Lernen» → die Kurskarte → «Starten». Die Startseite zeigt drei Ziele; «Erst prüfen, was ich schon "
                  "kann» — «bis zu 3 Fragen».\n"
                  "2. Zur Betrugsbewertung richtig, zum Zahlungsdienst falsch, zur Zahlungsdatenbank «Das weiß ich noch "
                  "nicht».\n"
                  "3. Der Plan: «Ihr Kurs: 2 von 3 Themen», «Sie können schon: Betrugsbewertung». «Lernen».\n"
                  "4. Zahlungsdienst: das Material, «Mich prüfen», zwei richtige in Folge — «Thema „Zahlungsdienst“ "
                  "abgeschlossen.» Ebenso die Zahlungsdatenbank.\n"
                  "5. Die Abschlussprüfung: 3 von 3 — «Bestanden». Auf der Kurskarte: «bestanden mit 100%». Ihre "
                  "Teamleiterin sieht ihre Antworten nicht — nur Lena selbst.",
            "en": "Lena from the payments team takes “On call for payments”.\n"
                  "1. “Learn” → the course card → “Start”. The start page shows three targets; “Check what I know "
                  "first” — “up to 3 questions”.\n"
                  "2. Fraud scoring — right; Payment service — wrong; Payments database — “I don't know this yet”.\n"
                  "3. The plan: “Your course: 2 of 3 topics”, “Already known: Fraud scoring”. “Learn”.\n"
                  "4. Payment service: the material, “Check me”, two right in a row — “Topic “Payment service” "
                  "closed.” The same with Payments database.\n"
                  "5. The final check: 3 of 3 — “Passed”. On the course card: “passed with 100%”. Her team lead does "
                  "not see her answers — only Lena does.",
        },
        items=[
            sc(ru=("Новый сотрудник ни разу не работал с темой курса и нажал «Тема для меня новая — начать с начала». Что "
                   "дальше?",
                   ["Диагностика всё равно, только короче",
                    "Без проверки: все темы по порядку, в конце — итоговая проверка",
                    "Сразу итоговая проверка",
                    "Курс засчитан как сданный"], 1),
               de=("Ein neuer Kollege kennt das Kursthema überhaupt nicht und drückt «Das ist neu für mich — von vorn "
                   "beginnen». Was folgt?",
                   ["Trotzdem eine Diagnose, nur kürzer",
                    "Ohne Prüfung: alle Themen der Reihe nach, am Ende die Abschlussprüfung",
                    "Sofort die Abschlussprüfung",
                    "Der Kurs gilt als bestanden"], 1),
               en=("A new colleague has never worked with the course's subject and presses “I'm new to this — start from "
                   "the beginning”. What follows?",
                   ["A diagnostic anyway, just shorter",
                    "No check first: every topic in order, the final check at the end",
                    "The final check straight away",
                    "The course counts as passed"], 1)),
            sc(ru=("В диагностике вы верно ответили на тему «Группировка», которая требует «Выборку»; о «Выборке» не "
                   "спрашивали. Где «Выборка» в плане?",
                   ["Первой в списке тем — её не проверяли",
                    "В строке «Не спрашивали — …»: считается знакомой, но не проверенной, и в план не входит",
                    "В строке «Уже знаете: …» как доказанная",
                    "Нигде: курс её забыл"], 1),
               de=("In der Diagnose haben Sie das Thema „Gruppierung“ richtig beantwortet, das „Abfrage“ voraussetzt; "
                   "nach „Abfrage“ wurde nicht gefragt. Wo steht „Abfrage“ im Plan?",
                   ["Als erstes Thema der Liste — es wurde nicht geprüft",
                    "In der Zeile «Nicht gefragt — …»: als bekannt angenommen, nicht geprüft, und nicht im Plan",
                    "In der Zeile «Sie können schon: …» als bewiesen",
                    "Nirgends: der Kurs hat es vergessen"], 1),
               en=("In the diagnostic you answered “Grouping” right, which requires “Selecting”; nobody asked about "
                   "“Selecting”. Where is “Selecting” in the plan?",
                   ["First in the list of topics — it was not checked",
                    "In the line “Not asked — …”: assumed known, not checked, and left out of the plan",
                    "In the line “Already known: …” as proven",
                    "Nowhere: the course forgot it"], 1)),
            sc(ru=("Вы руководитель и автор курса. Можно ли посмотреть, как сотрудник ответил на вопросы?",
                   ["Да, на панели курса у каждой цели",
                    "Да, в истории узла каждой темы",
                    "Нет: ответы и прогресс видит только сам учащийся, в граф они не пишутся",
                    "Только после того, как он сдаст итоговую проверку"], 2),
               de=("Sie leiten das Team und haben den Kurs geschrieben. Können Sie sehen, wie ein Kollege die Fragen "
                   "beantwortet hat?",
                   ["Ja, im Kursfenster bei jedem Ziel",
                    "Ja, in der Historie des Knotens jedes Themas",
                    "Nein: Antworten und Fortschritt sieht nur der Lernende selbst, in den Graphen kommen sie nicht",
                    "Erst wenn er die Abschlussprüfung bestanden hat"], 2),
               en=("You lead the team and wrote the course. Can you see how a colleague answered the questions?",
                   ["Yes, on the course panel under each target",
                    "Yes, in each topic's node history",
                    "No: answers and progress are seen by the learner alone and never written into the graph",
                    "Only after they pass the final check"], 2)),
        ],
    ),
]


