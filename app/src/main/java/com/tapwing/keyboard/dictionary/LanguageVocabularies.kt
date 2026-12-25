// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-language offline vocabularies, O(1) prefix/SymSpell/diacritic indexes, typo tables,
 * German morphological noun capitalization, conversational next-word bigrams/trigrams,
 * and emoji triggers supporting DE, EN, FR, ES, IT, PT, NL, PL, and TR.
 */
object LanguageVocabularies {

    val germanNeverAutoCapMidSentence = setOf(
        "und", "oder", "aber", "denn", "doch", "sondern", "weil", "dass", "ob", "wenn",
        "falls", "während", "obwohl", "damit", "bevor", "nachdem", "seit", "bis", "als", "wie",
        "ich", "du", "er", "sie", "es", "wir", "ihr", "mich", "mir", "dich", "dir", "sich",
        "uns", "euch", "ihm", "ihn", "ihnen", "man", "wer", "was", "wo", "wann", "warum",
        "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "eines", "einem", "einen",
        "kein", "keine", "keinen", "keinem", "keiner", "mein", "meine", "dein", "deine",
        "sein", "seine", "unser", "unsere", "euer", "eure", "dieser", "diese", "dieses",
        "in", "im", "an", "am", "auf", "aus", "bei", "beim", "für", "gegen", "mit", "nach",
        "ohne", "über", "um", "unter", "von", "vom", "vor", "zu", "zum", "zur", "zwischen",
        "nicht", "auch", "noch", "nur", "schon", "sehr", "mehr", "viel", "gut", "mal", "so",
        "ist", "sind", "war", "waren", "bin", "bist", "hat", "haben", "hatte", "wird", "werden",
        "kann", "können", "muss", "müssen", "soll", "sollen", "will", "wollen", "darf", "möchte",
        "hier", "dort", "da", "dann", "danach", "jetzt", "heute", "morgen", "gestern", "immer",
        "nie", "oft", "gerne", "gern", "bitte", "danke", "ja", "nein", "okay", "ok",
        "genug", "jung", "kurz", "lang", "schnell", "einfach", "richtig", "falsch", "wichtig", "alter"
    )

    val germanNounPrecursors = setOf(
        "der", "die", "das", "den", "dem", "des",
        "ein", "eine", "einen", "einem", "einer", "eines",
        "kein", "keine", "keinen", "keinem", "keiner",
        "mein", "meine", "meinen", "meinem", "meiner",
        "dein", "deine", "deinen", "deinem", "deiner",
        "sein", "seine", "unser", "unsere", "euer", "eure",
        "im", "am", "zum", "zur", "vom", "beim", "ins", "ans", "aufs",
        "guten", "gute", "guter", "gutes", "schönen", "schöne",
        "lieben", "liebe", "neuen", "neue", "alten", "alte"
    )

    val germanGreetingPrecursors = setOf(
        "guten", "gute", "schönen", "schöne"
    )

    val germanGreetingTimeNouns = setOf(
        "morgen", "abend", "tag", "nacht", "mittag", "vormittag", "nachmittag"
    )

    val germanCapitalNouns = setOf(
        "zeit", "tag", "jahr", "woche", "monat", "stunde", "minute", "sekunde", "uhr", "termin",
        "nachricht", "text", "bild", "foto", "video", "handy", "telefon", "anruf", "antwort",
        "problem", "lösung", "projekt", "arbeit", "büro", "firma", "team", "chef", "haus", "wohnung",
        "zimmer", "küche", "auto", "fahrrad", "bus", "freund", "freundin", "familie", "mutter", "vater",
        "bruder", "schwester", "kind", "kinder", "kollege", "kollegin", "kunde", "meeting", "kaffee",
        "tee", "wasser", "frühstück", "mittagessen", "abendessen", "restaurant", "supermarkt",
        "idee", "grund", "beispiel", "dokument", "datei", "ordner", "link", "seite", "app", "system",
        "tastatur", "sprache", "einstellung", "einstellungen", "update", "version", "fehler", "funktion",
        "rechnung", "vertrag", "angebot", "bestellung", "lieferung", "paket", "preis", "geld", "euro",
        "bank", "konto", "karte", "adresse", "name", "vorname", "nachname", "nummer", "passwort",
        "datum", "kalender", "montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag",
        "sonntag", "januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september",
        "oktober", "november", "dezember", "wochenende", "urlaub", "ferien", "reise", "hotel", "flug",
        "flughafen", "zug", "bahnhof", "straße", "platz", "stadt", "dorf", "land", "welt", "wetter",
        "sonne", "regen", "schnee", "wind", "sommer", "winter", "frühling", "herbst", "abend", "nacht",
        "mittag", "nachmittag", "vormittag", "gruß", "hilfe", "erfolg", "glück",
        "spaß", "freude", "herz", "kopf", "hand", "auge", "augen", "arzt", "krankenhaus",
        "apotheke", "schule", "uni", "universität", "prüfung", "kurs", "buch", "film", "musik", "spiel",
        "sport", "training", "verein", "party", "geburtstag", "geschenk", "plan", "ziel",
        "richtung", "anfang", "ende", "mitte", "pause", "chance", "meinung", "erfahrung", "gefühl",
        "gedanke", "entscheidung", "überraschung", "möglichkeit", "situation", "moment", "augenblick",
        "ahnung", "stress", "ding", "sache", "sachen", "thema", "punkt", "liste", "aufgabe",
        "aufgaben", "notiz", "notizen", "erinnerung", "vorschlag", "status", "details", "info", "infos",
        "informationen", "kontakt", "profil", "e-mail", "email", "telefonnummer", "handynummer",
        "postleitzahl", "geburtsdatum", "wohnort", "anschrift", "ergebnis",
        "ergebnisse", "browser", "internet", "wlan", "akku", "speicher", "kamera", "mikrofon"
    )

    private val germanNounSuffixExceptions = setOf(
        "klein", "allein",
        "genug", "jung", "eng", "lang", "streng", "gesund", "bunt", "rund",
        "machen", "lachen", "wachen", "suchen", "buchen", "kochen", "sprechen", "stechen",
        "brechen", "rechnen", "riechen", "kriechen", "weichen", "reichen", "gleichen", "streichen",
        "brauchen", "rauchen", "tauchen", "hauchen", "fluchen", "versuchen", "besuchen",
        "welchen", "solchen", "manchen", "zwischen", "bisschen", "ein bisschen", "geschehen"
    )

    /**
     * German morphological noun detector (like Gboard): words ending in unambiguous noun-forming
     * suffixes (-ung, -heit, -keit, -schaft, -tion, -tät, -ismus, -ment, -nis, -lein) are nouns.
     */
    fun isLikelyGermanNounBySuffix(lowerWord: String): Boolean {
        if (lowerWord.length < 5) return false
        if (lowerWord in germanNeverAutoCapMidSentence ||
            lowerWord in germanNounSuffixExceptions ||
            isKnownBilingualLoanword(lowerWord) ||
            indexFor("en").lowerToCanonical.containsKey(lowerWord)
        ) {
            return false
        }
        return lowerWord.endsWith("ung") ||
            lowerWord.endsWith("ungen") ||
            lowerWord.endsWith("heit") ||
            lowerWord.endsWith("heiten") ||
            lowerWord.endsWith("keit") ||
            lowerWord.endsWith("keiten") ||
            lowerWord.endsWith("schaft") ||
            lowerWord.endsWith("schaften") ||
            lowerWord.endsWith("tion") ||
            lowerWord.endsWith("tionen") ||
            lowerWord.endsWith("tät") ||
            lowerWord.endsWith("täten") ||
            lowerWord.endsWith("ismus") ||
            lowerWord.endsWith("ment") ||
            lowerWord.endsWith("mente") ||
            lowerWord.endsWith("nis") ||
            lowerWord.endsWith("nisse") ||
            lowerWord.endsWith("lein")
    }

    val germanWords = listOf(
        "ich", "und", "die", "der", "das", "ist", "nicht", "ein", "es", "du", "zu", "in",
        "wir", "auf", "mit", "sie", "für", "auch", "eine", "haben", "so", "wie", "aber",
        "noch", "mir", "mich", "wenn", "was", "dann", "an", "am", "im", "von",
        "kann", "kannst", "habe", "hast", "hat", "bin", "bist", "sind", "war", "waren", "wird", "werden", "dass", "bei", "nach",
        "oder", "nur", "schon", "hier", "mal", "ja", "nein", "danke", "bitte", "hallo",
        "gut", "gute", "guten", "heute", "morgen", "gestern", "jetzt", "gleich", "gerade",
        "immer", "wieder", "mehr", "sehr", "viel", "viele", "vielleicht", "eigentlich",
        "natürlich", "klar", "genau", "super", "perfekt", "okay", "alles", "alle",
        "machen", "macht", "gemacht", "gehen", "geht", "gegangen", "kommen", "kommt", "gekommen", "sehen", "sieht", "gesehen",
        "sagen", "sagt", "gesagt", "wissen", "weiß", "gewusst", "geben", "gibt", "gegeben", "nehmen", "nimmt", "genommen",
        "finden", "findet", "gefunden", "bleiben", "bleibt", "geblieben",
        "brauchen", "brauche", "braucht", "wollen", "will", "willst", "wollte", "können", "könnt", "konnte", "könnte", "könntest",
        "müssen", "muss", "musst", "musste", "müsste", "sollen", "soll", "sollst", "sollte", "sollten",
        "dürfen", "darf", "darfst", "durfte", "mochte", "möchte", "möchtest", "möchten", "würde", "würdest", "würden",
        "hätte", "hättest", "hätten", "wäre", "wärst", "wären",
        "dein", "deine", "deinen", "deinem", "deiner", "mein", "meine", "meinen", "meinem", "meiner",
        "sein", "seine", "seinen", "seinem", "ihr", "ihre", "ihren", "unser", "unsere", "unseren", "euer", "eure",
        "dieser", "diese", "dieses", "diesen", "diesem", "jeder", "jede", "jedes", "jeden", "jemand", "niemand",
        "etwas", "nichts", "einfach", "schnell", "schneller", "kurz", "lange", "länger", "später", "früher",
        "zusammen", "allein", "alleine", "fertig", "möglich", "wichtig", "wichtiger", "richtig", "falsch",
        "schön", "schöne", "schönen", "groß", "große", "größer", "klein", "kleine", "neu", "neue", "neuen", "alt", "alte", "letzte", "nächste", "nächsten",
        "über", "unter", "vor", "hinter", "zwischen", "durch", "gegen", "ohne", "wegen", "während", "seit", "bis", "beim", "zum", "zur", "vom", "ins", "ans", "aufs",
        "weil", "obwohl", "damit", "deshalb", "deswegen", "trotzdem", "übrigens", "außerdem", "allerdings", "jedoch", "sondern",
        "hoffentlich", "leider", "wahrscheinlich", "bestimmt", "wirklich", "total", "absolut", "definitiv", "sicher", "sicherlich",
        "gerne", "gern", "sofort", "zuerst", "danach", "vorbei", "zurück", "unterwegs", "dabei", "dafür", "dagegen", "damit", "darüber", "darauf", "daran", "davon",
        "warum", "wieso", "weshalb", "wann", "wo", "wohin", "woher", "wer", "wen", "wem", "welche", "welcher", "welches",
        "Zeit", "Tag", "Tage", "Jahr", "Jahre", "Woche", "Wochen", "Monat", "Monate", "Stunde", "Stunden", "Minute", "Minuten", "Sekunde", "Uhr", "Termin", "Termine",
        "Nachricht", "Nachrichten", "Text", "Bild", "Bilder", "Foto", "Fotos", "Video", "Handy", "Telefon", "Telefonnummer", "Handynummer", "Anruf", "Antwort", "Frage", "Fragen",
        "Problem", "Probleme", "Lösung", "Projekt", "Arbeit", "Büro", "Firma", "Team", "Chef", "Haus", "Wohnung", "Zimmer", "Küche", "Auto", "Fahrrad", "Bus", "Bahn", "Zug", "Weg",
        "Freund", "Freundin", "Freunde", "Familie", "Mutter", "Vater", "Bruder", "Schwester", "Kind", "Kinder", "Kollege", "Kollegin", "Kollegen", "Kunde", "Kunden", "Meeting",
        "Kaffee", "Tee", "Wasser", "Essen", "Frühstück", "Mittagessen", "Abendessen", "Restaurant", "Supermarkt", "Einkauf",
        "Idee", "Ideen", "Grund", "Gründe", "Beispiel", "Dokument", "Datei", "Ordner", "Link", "Seite", "App", "System",
        "Tastatur", "Sprache", "Einstellung", "Einstellungen", "Update", "Version", "Fehler", "Funktion", "Vorschlag", "Vorschläge",
        "Rechnung", "Vertrag", "Angebot", "Bestellung", "Lieferung", "Paket", "Preis", "Geld", "Euro", "Bank", "Konto", "Karte",
        "Adresse", "Anschrift", "Straße", "Postleitzahl", "Stadt", "Ort", "Land", "Name", "Vorname", "Nachname", "Nummer", "Passwort", "Profil", "E-Mail",
        "Datum", "Geburtsdatum", "Alter", "Kalender", "Wochenende", "Urlaub", "Ferien", "Reise", "Hotel", "Flug", "Flughafen", "Bahnhof", "Wetter", "Sonne", "Regen", "Schnee",
        "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag",
        "Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember",
        "Morgen", "Vormittag", "Mittag", "Nachmittag", "Abend", "Nacht", "Grüße", "Gruß", "Liebe", "Viele", "Dank", "Hilfe", "Erfolg", "Glück", "Spaß", "Freude",
        "Ahnung", "Stress", "Sache", "Thema", "Punkt", "Liste", "Aufgabe", "Aufgaben", "Notiz", "Erinnerung", "Status", "Details", "Kontakt", "Information", "Informationen",
        "Entscheidung", "Möglichkeit", "Wahrscheinlichkeit", "Meinung", "Erfahrung", "Gefühl", "Gedanke", "Situation", "Moment", "Überraschung", "Besserung",
        "schicken", "schicke", "geschickt", "schreiben", "schreibe", "geschrieben", "lesen", "lese", "gelesen", "schauen", "schaue", "geschaut",
        "telefonieren", "anrufen", "rufe", "angerufen", "treffen", "treffe", "getroffen", "sprechen", "spreche", "gesprochen", "reden",
        "denken", "denke", "gedacht", "glauben", "glaube", "geglaubt", "hoffen", "hoffe", "gehofft", "freuen", "freue", "gefreut", "wünschen", "wünsche",
        "verstehen", "verstehe", "verstanden", "erklären", "helfen", "helfe", "geholfen", "arbeiten", "arbeite", "gearbeitet", "lernen", "lerne", "gelernt",
        "testen", "teste", "getestet", "läuft", "laufen", "fahren", "fahre", "gefahren", "kaufen", "kaufe", "gekauft", "bestellen", "bestellt",
        "bezahlen", "bezahlt", "bringen", "bringe", "gebracht", "holen", "hole", "geholt", "zeigen", "zeige", "gezeigt", "fragen", "frage", "gefragt",
        "antworten", "antworte", "geantwortet", "warten", "warte", "gewartet", "suchen", "suche", "gesucht", "prüfen", "prüfe", "geprüft",
        "ändern", "geändert", "löschen", "gelöscht", "speichern", "gespeichert", "öffnen", "geöffnet", "schließen", "geschlossen", "starten", "gestartet",
        "senden", "gesendet", "teilen", "geteilt", "nutzen", "nutze", "genutzt", "verwenden", "probieren", "versuchen", "versuche", "versucht",
        "vereinbaren", "vereinbart", "planen", "geplant", "erledigen", "erledigt", "klappen", "klappt", "geklappt", "passen", "passt", "gepasst",
        "stimmen", "stimmt", "gestimmt", "funktioniert", "funktionieren", "melde", "melden", "gemeldet", "bescheid", "Bescheid",
        "bisschen", "einmal", "zweimal", "manchmal", "selten", "häufig", "oft", "meistens", "normalerweise", "tatsächlich", "besonders", "genauso",
        "ebenfalls", "eben", "halt", "irgendwie", "irgendwann", "irgendwo", "überall", "nirgendwo", "draußen", "drinnen", "oben", "unten", "links", "rechts",
        "interessant", "spannend", "lustig", "nett", "freundlich", "herzlich", "pünktlich", "direkt", "lokal", "privat", "aktuell", "besser", "beste", "besten",
        "schlecht", "schwer", "leicht", "teuer", "günstig", "kostenlos", "frei", "voll", "leer", "warm", "kalt", "müde", "wach", "gesund", "krank",
        "geht's", "gibt's", "wird's", "hab's", "mach's", "wenn's", "weil's", "tschüss", "servus", "moin", "hi", "hey", "super", "cool", "klasse", "prima", "toll", "dran"
    )

    val englishWords = listOf(
        "the", "and", "to", "you", "I", "that", "it", "is", "in", "for", "of", "on",
        "with", "this", "we", "are", "be", "have", "not", "but", "what", "so", "can",
        "do", "if", "just", "my", "your", "me", "at", "from", "will", "about", "all",
        "they", "as", "or", "an", "would", "there", "like", "out", "up", "when", "know",
        "how", "get", "go", "time", "good", "great", "now", "here", "make", "see",
        "think", "also", "well", "want", "need", "back", "one", "could", "should",
        "hello", "hey", "hi", "thanks", "thank", "please", "sorry", "okay", "yes", "no",
        "today", "tomorrow", "yesterday", "morning", "afternoon", "evening", "night", "week", "weekend", "month",
        "year", "hour", "minute", "second", "meeting", "message", "text", "email", "phone", "number", "call",
        "work", "office", "company", "project", "team", "home", "house", "address", "street", "city", "country",
        "friend", "friends", "family", "coffee", "water", "lunch", "dinner", "breakfast", "restaurant",
        "really", "actually", "probably", "definitely", "maybe", "always", "never", "often",
        "sometimes", "usually", "already", "still", "soon", "later", "right", "sure", "certainly", "absolutely",
        "perfect", "awesome", "amazing", "nice", "happy", "glad", "helpful", "important", "possible", "available",
        "ready", "done", "finished", "check", "checked", "send", "sent", "share", "shared", "update", "updated",
        "review", "reply", "confirm", "confirmed", "schedule", "scheduled", "build", "create", "change", "improve",
        "keyboard", "voice", "language", "settings", "search", "browser", "website", "link", "file", "document",
        "because", "although", "however", "between", "around", "before", "after", "during", "through", "without", "together",
        "everyone", "everything", "someone", "something", "anything", "nothing", "anywhere", "everywhere",
        "don't", "can't", "won't", "didn't", "doesn't", "isn't", "aren't", "wasn't", "weren't", "haven't", "hasn't",
        "I'm", "I've", "I'll", "I'd", "you're", "you've", "you'll", "it's", "that's", "what's", "let's",
        "we're", "we've", "we'll", "they're", "they've", "they'll", "he's", "she's", "there's", "here's",
        "question", "questions", "answer", "problem", "issue", "solution", "idea", "ideas", "plan", "note", "notes",
        "list", "task", "tasks", "reminder", "calendar", "date", "birthday", "name", "first", "last", "age", "profile",
        "been", "being", "was", "were", "has", "had", "does", "did", "doing", "going", "coming", "looking", "working",
        "trying", "waiting", "talking", "asking", "telling", "saying", "getting", "making", "taking", "giving", "using",
        "find", "found", "keep", "kept", "leave", "left", "feel", "felt", "bring", "brought", "start", "started",
        "stop", "stopped", "open", "close", "save", "saved", "delete", "edit", "copy", "paste", "help", "try", "tried",
        "hear", "heard", "talk", "speak", "read", "write", "wrote", "written", "watch", "play", "run", "running",
        "drive", "walk", "travel", "flight", "hotel", "train", "car", "weather", "rain", "sun", "cold", "warm",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "best", "better", "worse", "most", "more", "less", "many", "much", "some", "any", "every", "other", "another",
        "same", "different", "new", "old", "big", "small", "long", "short", "fast", "quick", "quickly", "slow", "easy", "hard",
        "free", "busy", "late", "early", "next", "previous", "current", "local", "private", "secure", "smart",
        "sounds", "looks", "seems", "means", "works", "happened", "remember", "forget", "understand", "agree", "hope", "wish",
        "love", "miss", "appreciate", "welcome", "congrats", "cheers", "regards", "sincerely", "bye", "worries", "way", "lot",
        "function", "comment", "option", "action", "section", "moment", "element", "payment", "statement"
    )

    val frenchWords = listOf(
        "je", "de", "est", "pas", "le", "la", "et", "à", "un", "une", "que", "pour",
        "il", "elle", "nous", "vous", "ils", "dans", "en", "du", "des", "au", "aux",
        "ce", "cette", "ces", "mon", "ma", "mes", "ton", "ta", "son", "sa", "notre",
        "votre", "mais", "ou", "donc", "avec", "sans", "sur", "sous", "par", "plus",
        "très", "bien", "bon", "bonne", "bonjour", "salut", "merci", "oui", "non",
        "pardon", "désolé", "d'accord", "aujourd'hui", "demain", "hier", "maintenant",
        "toujours", "jamais", "souvent", "peut-être", "vrai", "faire", "fait", "aller",
        "vais", "venir", "voir", "dire", "savoir", "pouvoir", "vouloir", "devoir",
        "être", "avoir", "suis", "es", "sommes", "êtes", "sont", "ai", "as", "avons",
        "avez", "ont", "temps", "jour", "semaine", "mois", "année", "heure", "minute",
        "message", "travail", "projet", "réunion", "café", "ami", "famille", "maison",
        "problème", "question", "réponse", "idée", "clavier", "langue", "paramètres",
        "parce", "quand", "comment", "pourquoi", "où", "qui", "quoi", "quel", "quelle",
        "encore", "déjà", "après", "avant", "pendant", "chez", "vers", "entre", "aussi",
        "beaucoup", "peu", "trop", "tout", "tous", "toute", "rien", "quelque", "chose",
        "numéro", "téléphone", "adresse", "prénom", "nom", "français"
    )

    val spanishWords = listOf(
        "de", "la", "que", "el", "en", "y", "a", "los", "se", "del", "las", "un", "por",
        "con", "no", "una", "su", "para", "es", "al", "lo", "como", "más", "pero",
        "sus", "le", "ya", "o", "este", "sí", "porque", "esta", "entre", "cuando",
        "muy", "sin", "sobre", "también", "me", "hasta", "hay", "donde", "quien",
        "desde", "todo", "nos", "durante", "todos", "uno", "les", "ni", "contra",
        "hola", "gracias", "por favor", "perdón", "buenos", "días", "tardes", "noches",
        "hoy", "mañana", "ayer", "ahora", "siempre", "nunca", "después", "antes",
        "bien", "bueno", "buena", "mejor", "grande", "pequeño", "nuevo", "nueva",
        "hacer", "tener", "estar", "ser", "ir", "ver", "dar", "saber", "querer", "poder",
        "tengo", "tienes", "tiene", "estoy", "está", "estamos", "soy", "eres", "somos",
        "tiempo", "día", "semana", "mes", "año", "hora", "minuto", "trabajo", "casa",
        "mensaje", "proyecto", "reunión", "café", "amigo", "familia", "problema",
        "pregunta", "respuesta", "idea", "teclado", "idioma", "ajustes", "aquí", "allí",
        "número", "teléfono", "dirección", "nombre", "apellido", "español"
    )

    val italianWords = listOf(
        "di", "che", "è", "e", "la", "il", "un", "a", "per", "in", "non", "una", "sono",
        "con", "si", "da", "mi", "le", "ti", "lo", "ha", "ho", "ma", "come", "più",
        "anche", "questo", "questa", "quello", "ciao", "salve", "grazie", "prego",
        "scusa", "buongiorno", "buonasera", "oggi", "domani", "ieri", "adesso", "sempre",
        "mai", "bene", "buono", "buona", "molto", "poco", "tutto", "tutti", "niente",
        "fare", "stare", "essere", "avere", "andare", "venire", "dire", "sapere",
        "potere", "volere", "vedere", "posso", "può", "voglio", "tempo", "giorno",
        "settimana", "mese", "anno", "ora", "minuto", "lavoro", "casa", "messaggio",
        "progetto", "riunione", "caffè", "amico", "famiglia", "problema", "domanda",
        "risposta", "idea", "tastiera", "lingua", "impostazioni", "perché", "quando", "dove"
    )

    val portugueseWords = listOf(
        "de", "a", "o", "que", "e", "do", "da", "em", "um", "para", "é", "com", "não",
        "uma", "os", "no", "se", "na", "por", "mais", "as", "dos", "como", "mas",
        "foi", "ao", "ele", "das", "tem", "à", "seu", "sua", "ou", "ser", "quando",
        "muito", "há", "nos", "já", "está", "eu", "também", "só", "pelo", "pela", "até",
        "olá", "oi", "obrigado", "obrigada", "por favor", "desculpa", "bom", "boa",
        "hoje", "amanhã", "ontem", "agora", "sempre", "nunca", "depois", "antes",
        "bem", "melhor", "grande", "novo", "nova", "fazer", "ter", "ir", "ver", "dar",
        "saber", "querer", "poder", "tempo", "dia", "semana", "mês", "ano", "hora",
        "trabalho", "casa", "mensagem", "projeto", "reunião", "café", "amigo", "família"
    )

    val dutchWords = listOf(
        "de", "van", "een", "het", "en", "in", "ik", "dat", "is", "te", "op", "voor",
        "met", "zijn", "niet", "aan", "er", "maar", "om", "ook", "als", "dan", "nog",
        "wel", "bij", "uit", "naar", "wat", "wie", "waar", "wanneer", "waarom", "hoe",
        "hallo", "hoi", "bedankt", "dank", "alsjeblieft", "alstublieft", "sorry",
        "ja", "nee", "goed", "beter", "vandaag", "morgen", "gisteren", "nu", "altijd",
        "nooit", "misschien", "eigenlijk", "natuurlijk", "hebben", "kunnen", "willen",
        "moeten", "gaan", "komen", "doen", "maken", "zien", "zeggen", "weten", "tijd",
        "dag", "week", "maand", "jaar", "uur", "werk", "huis", "bericht", "koffie"
    )

    val polishWords = listOf(
        "w", "i", "nie", "na", "z", "do", "to", "się", "jest", "że", "o", "jak", "a",
        "co", "za", "od", "po", "ale", "tak", "czy", "już", "tylko", "może", "bardzo",
        "cześć", "dzień", "dobry", "dziękuję", "proszę", "przepraszam", "dobrze",
        "dzisiaj", "jutro", "wczoraj", "teraz", "zawsze", "nigdy", "kiedy", "gdzie",
        "dlaczego", "czas", "tydzień", "miesiąc", "rok", "godzina", "praca", "dom",
        "wiadomość", "projekt", "spotkanie", "kawa", "klawiatura", "język", "ustawienia"
    )

    val turkishWords = listOf(
        "ve", "bir", "bu", "da", "de", "ne", "için", "ile", "çok", "ben", "sen", "o",
        "biz", "siz", "var", "yok", "ama", "fakat", "çünkü", "nasıl", "neden", "nerede",
        "merhaba", "selam", "teşekkürler", "teşekkür", "lütfen", "özür", "evet", "hayır",
        "günaydın", "iyi", "güzel", "bugün", "yarın", "dün", "şimdi", "her", "zaman",
        "asla", "belki", "tamam", "yapmak", "gitmek", "gelmek", "görmek", "bilmek",
        "gün", "hafta", "ay", "yıl", "saat", "iş", "ev", "mesaj", "kahve"
    )

    val russianWords = listOf(
        "и", "в", "не", "на", "я", "быть", "что", "он", "с", "как", "это", "по",
        "но", "они", "к", "у", "ты", "из", "мы", "за", "вы", "так", "же", "от",
        "сказать", "этот", "который", "мочь", "человек", "о", "один", "ещё", "бы",
        "такой", "только", "себя", "своё", "какой", "когда", "уже", "для", "вот",
        "кто", "да", "говорить", "год", "знать", "мой", "до", "или", "если",
        "время", "рука", "нет", "самый", "ни", "стать", "большой", "даже", "другой",
        "наш", "свой", "ну", "под", "где", "дело", "есть", "сам", "раз", "чтобы",
        "два", "там", "чем", "глаз", "жизнь", "первый", "день", "тут", "ничто",
        "потом", "очень", "хотеть", "ли", "при", "голова", "надо", "без", "видеть",
        "привет", "здравствуйте", "спасибо", "пожалуйста", "хорошо", "ладно",
        "отлично", "сегодня", "завтра", "вчера", "сейчас", "пока", "дома", "работа",
        "сообщение", "телефон", "встреча", "кофе", "друг", "дом", "город", "утро",
        "вечер", "ночь", "неделя", "месяц", "минута", "час", "книга", "вода",
        "еда", "погода", "дорога", "помощь", "вопрос", "ответ", "проект", "команда",
        "письмо", "почта", "номер", "адрес", "имя", "улица", "музыка", "фото",
        "видео", "ссылка", "список", "план", "цель", "идея", "результат", "новости"
    )

    val ukrainianWords = listOf(
        "і", "в", "не", "на", "що", "з", "та", "до", "я", "у", "це", "як", "за",
        "від", "ви", "але", "ти", "ми", "він", "вона", "вони", "про", "для", "так",
        "чи", "по", "вже", "ще", "тільки", "коли", "бо", "тому", "хто", "де",
        "може", "бути", "має", "треба", "добре", "дякую", "привіт", "вітаю",
        "будь", "ласка", "вибачте", "сьогодні", "завтра", "вчора", "зараз", "потім",
        "завжди", "ніколи", "дуже", "багато", "мало", "новий", "великий", "гарний",
        "час", "день", "ніч", "ранок", "вечір", "рік", "тиждень", "місяць", "година",
        "хвилина", "робота", "дім", "місто", "країна", "людина", "друг", "сім'я",
        "життя", "слово", "думка", "ідея", "питання", "відповідь", "справа", "план",
        "зустріч", "повідомлення", "лист", "телефон", "кава", "вода", "їжа", "книга",
        "дорога", "допомога", "новини", "музика", "фото", "відео", "погода", "проєкт",
        "команда", "успіх", "разом", "швидко", "просто", "точно", "звісно", "гаразд",
        "чудово", "чекаю", "пишу", "роблю", "іду", "бачу", "знаю", "хочу", "можу"
    )

    val arabicWords = listOf(
        "في", "من", "على", "إلى", "أن", "هذا", "هذه", "مع", "عن", "لا", "ما", "هو",
        "هي", "نحن", "أنت", "هم", "كان", "كانت", "يكون", "كل", "بعد", "قبل", "بين",
        "عند", "أو", "ثم", "لكن", "حتى", "إذا", "لأن", "كيف", "لماذا", "أين", "متى",
        "مرحبا", "أهلا", "السلام", "شكرا", "عفوا", "من فضلك", "نعم", "نعم", "حسنا",
        "تمام", "جيد", "ممتاز", "رائع", "اليوم", "غدا", "أمس", "الآن", "لاحقا", "دائما",
        "أبدا", "كثير", "قليل", "جديد", "كبير", "صغير", "بيت", "عمل", "مدينة", "وقت",
        "يوم", "أسبوع", "شهر", "سنة", "ساعة", "دقيقة", "صباح", "مساء", "ليل", "صديق",
        "عائلة", "رسالة", "هاتف", "موعد", "اجتماع", "قهوة", "ماء", "طعام", "كتاب",
        "سؤال", "جواب", "فكرة", "مشروع", "فريق", "مساعدة", "طريق", "سفر", "موسيقى",
        "صورة", "فيديو", "أخبار", "طقس", "خطة", "نتيجة", "اسم", "رقم", "عنوان", "بريد"
    )

    val greekWords = listOf(
        "και", "το", "να", "σε", "με", "του", "της", "τα", "για", "που", "είναι",
        "δεν", "από", "στο", "στη", "στον", "στην", "θα", "έχω", "έχει", "είμαι",
        "είσαι", "είμαστε", "αυτό", "αυτή", "εδώ", "εκεί", "τώρα", "μετά", "πριν",
        "πάντα", "ποτέ", "πολύ", "λίγο", "καλά", "καλό", "καλή", "ωραία", "τέλεια",
        "γεια", "καλημέρα", "καλησπέρα", "καληνύχτα", "ευχαριστώ", "παρακαλώ", "συγγνώμη",
        "ναι", "όχι", "εντάξει", "οκ", "σήμερα", "αύριο", "χθες", "χρόνος", "ημέρα",
        "εβδομάδα", "μήνας", "ώρα", "λεπτό", "πρωί", "βράδυ", "νύχτα", "σπίτι",
        "δουλειά", "πόλη", "φίλος", "οικογένεια", "μήνυμα", "τηλέφωνο", "ραντεβού",
        "καφές", "νερό", "φαγητό", "βιβλίο", "ερώτηση", "απάντηση", "ιδέα", "σχέδιο",
        "βοήθεια", "δρόμος", "ταξίδι", "μουσική", "φωτογραφία", "βίντεο", "καιρός",
        "όνομα", "αριθμός", "διεύθυνση", "νέα", "ομάδα", "έργο", "αποτέλεσμα"
    )

    val emojiTriggers = mapOf(
        "danke" to "🙏", "thanks" to "🙏", "thank" to "🙏", "merci" to "🙏", "gracias" to "🙏",
        "grazie" to "🙏", "obrigado" to "🙏", "bedankt" to "🙏", "dziękuję" to "🙏", "teşekkürler" to "🙏",
        "спасибо" to "🙏", "дякую" to "🙏", "شكرا" to "🙏", "ευχαριστώ" to "🙏",
        "herz" to "❤️", "liebe" to "❤️", "love" to "❤️", "amour" to "❤️", "amor" to "❤️",
        "amore" to "❤️", "liefde" to "❤️", "miłość" to "❤️", "aşk" to "❤️",
        "любовь" to "❤️", "любов" to "❤️", "حب" to "❤️", "αγάπη" to "❤️",
        "lachen" to "😂", "haha" to "😂", "lustig" to "😂", "funny" to "😂", "lol" to "😂",
        "feuer" to "🔥", "fire" to "🔥", "krass" to "🔥", "genial" to "🔥", "awesome" to "🔥",
        "ok" to "👍", "okay" to "👍", "top" to "👍", "gut" to "👍", "good" to "👍", "nice" to "👍", "cool" to "😎",
        "super" to "✨", "perfekt" to "✨", "perfect" to "✨", "parfait" to "✨", "perfecto" to "✨", "amazing" to "✨",
        "отлично" to "✨", "чудово" to "✨", "ممتاز" to "✨", "τέλεια" to "✨",
        "stern" to "⭐", "star" to "⭐",
        "kaffee" to "☕", "coffee" to "☕", "café" to "☕", "caffè" to "☕", "koffie" to "☕", "kawa" to "☕", "kahve" to "☕",
        "кофе" to "☕", "кава" to "☕", "قهوة" to "☕", "καφές" to "☕",
        "sonne" to "☀️", "sun" to "☀️", "soleil" to "☀️", "sol" to "☀️",
        "party" to "🎉", "glückwunsch" to "🎉", "congrats" to "🎉", "félicitations" to "🎉", "erfolg" to "🎉",
        "musik" to "🎵", "music" to "🎵", "musique" to "🎵", "música" to "🎵",
        "idee" to "💡", "idea" to "💡", "idée" to "💡",
        "zeit" to "⏰", "time" to "⏰", "uhr" to "⏰", "termin" to "📅", "meeting" to "📅",
        "geld" to "💶", "money" to "💵", "euro" to "💶",
        "hallo" to "👋", "hello" to "👋", "hey" to "👋", "bonjour" to "👋", "hola" to "👋", "ciao" to "👋", "merhaba" to "👋",
        "привет" to "👋", "привіт" to "👋", "مرحبا" to "👋", "γεια" to "👋",
        "tschüss" to "👋", "bye" to "👋",
        "traurig" to "😢", "sad" to "😢", "sorry" to "🙏", "entschuldigung" to "🙏",
        "check" to "✅", "erledigt" to "✅", "done" to "✅", "fertig" to "✅",
        "geburtstag" to "🎂", "birthday" to "🎂", "geschenk" to "🎁", "gift" to "🎁",
        "urlaub" to "🏖️", "vacation" to "🏖️", "strand" to "🏖️",
        "flug" to "✈️", "flight" to "✈️", "reise" to "✈️", "travel" to "✈️",
        "pizza" to "🍕", "essen" to "🍽️", "hunger" to "😋", "lecker" to "😋",
        "bier" to "🍺", "beer" to "🍺", "wein" to "🍷", "wine" to "🍷", "prost" to "🍻",
        "regen" to "🌧️", "rain" to "🌧️", "schnee" to "❄️", "snow" to "❄️",
        "sport" to "🏃", "gym" to "💪", "stark" to "💪", "strong" to "💪",
        "auto" to "🚗", "car" to "🚗", "zug" to "🚆", "train" to "🚆", "fahrrad" to "🚲",
        "hund" to "🐶", "dog" to "🐶", "katze" to "🐱", "cat" to "🐱",
        "kuss" to "😘", "kiss" to "😘", "umarmung" to "🤗", "hug" to "🤗",
        "müde" to "😴", "tired" to "😴", "schlafen" to "😴", "sleep" to "😴",
        "wichtig" to "❗", "achtung" to "⚠️", "warnung" to "⚠️", "rakete" to "🚀", "rocket" to "🚀",
        "telefon" to "📞", "anruf" to "📞", "call" to "📞", "email" to "✉️", "paket" to "📦", "haus" to "🏠", "home" to "🏠"
    )

    fun vocabularyFor(locale: String): List<String> = when (KeyboardLocales.baseLang(locale)) {
        "de" -> germanWords
        "en" -> englishWords
        "fr" -> frenchWords
        "es" -> spanishWords
        "it" -> italianWords
        "pt" -> portugueseWords
        "nl" -> dutchWords
        "pl" -> polishWords
        "tr" -> turkishWords
        "ru" -> russianWords
        "uk" -> ukrainianWords
        "ar" -> arabicWords
        "el" -> greekWords
        else -> englishWords
    }

    fun isSwissGerman(locale: String): Boolean =
        KeyboardLocales.normalizeLocaleCode(locale) == "de_CH"

    fun applySwissGermanOrthography(word: String, locale: String): String {
        if (!isSwissGerman(locale) || !word.contains('ß')) return word
        return word.replace("ß", "ss")
    }

    private val swissGermanTypoMap: Map<String, String> by lazy {
        buildMap {
            for ((k, v) in LanguageTypoMaps.germanTypoMap) {
                val converted = v.replace("ß", "ss")
                if (!k.equals(converted, ignoreCase = false)) {
                    put(k, converted)
                }
            }
        }
    }

    fun typoMapFor(locale: String): Map<String, String> = when (KeyboardLocales.baseLang(locale)) {
        "de" -> if (isSwissGerman(locale)) swissGermanTypoMap else LanguageTypoMaps.germanTypoMap
        "en" -> LanguageTypoMaps.englishTypoMap
        "fr" -> LanguageTypoMaps.frenchTypoMap
        "es" -> LanguageTypoMaps.spanishTypoMap
        "it" -> LanguageTypoMaps.italianTypoMap
        "pt" -> LanguageTypoMaps.portugueseTypoMap
        "nl" -> LanguageTypoMaps.dutchTypoMap
        "pl" -> LanguageTypoMaps.polishTypoMap
        "tr" -> LanguageTypoMaps.turkishTypoMap
        "ru" -> LanguageTypoMaps.russianTypoMap
        "uk" -> LanguageTypoMaps.ukrainianTypoMap
        "ar" -> LanguageTypoMaps.arabicTypoMap
        "el" -> LanguageTypoMaps.greekTypoMap
        else -> LanguageTypoMaps.englishTypoMap
    }

    fun hasPhraseNextWords(locale: String, previousWord: String, previousTwoWord: String): Boolean {
        if (previousWord.isBlank() || previousTwoWord.isBlank()) return false
        val language = KeyboardLocales.baseLang(locale)
        val phrase = "${previousTwoWord.lowercase()} ${previousWord.lowercase()}"
        return LanguageNextWordsData.nextWordPhrases[language]?.containsKey(phrase) == true
    }

    fun commonNextWords(locale: String, previousWord: String, previousTwoWord: String = ""): List<String> {
        val language = KeyboardLocales.baseLang(locale)
        val word = previousWord.lowercase()
        if (previousTwoWord.isNotEmpty()) {
            val phrase = "${previousTwoWord.lowercase()} $word"
            LanguageNextWordsData.nextWordPhrases[language]?.get(phrase)?.let { return it }
        }
        return when (language) {
            "de" -> LanguageNextWordsData.germanNextWords[word]
            "en" -> LanguageNextWordsData.englishNextWords[word]
            else -> LanguageNextWordsData.extraLangNextWords[language]?.get(word)
        }.orEmpty()
    }

    fun defaultEmptyChipsFor(locale: String): List<String> = when (KeyboardLocales.baseLang(locale)) {
        "de" -> listOf("Hallo", "Danke", "Okay")
        "fr" -> listOf("Bonjour", "Merci", "D'accord")
        "es" -> listOf("Hola", "Gracias", "Vale")
        "it" -> listOf("Ciao", "Grazie", "Va bene")
        "pt" -> listOf("Olá", "Obrigado", "Tudo bem")
        "nl" -> listOf("Hallo", "Bedankt", "Oké")
        "pl" -> listOf("Cześć", "Dziękuję", "Dobrze")
        "tr" -> listOf("Merhaba", "Teşekkürler", "Tamam")
        "ru" -> listOf("Привет", "Спасибо", "Хорошо")
        "uk" -> listOf("Привіт", "Дякую", "Добре")
        "ar" -> listOf("مرحبا", "شكرا", "حسنا")
        "el" -> listOf("Γεια", "Ευχαριστώ", "Εντάξει")
        else -> listOf("Hello", "Thanks", "Okay")
    }

    /**
     * Pre-computed O(1) lookup index for a language's built-in vocabulary:
     * - 1-char & 2-char prefix buckets (instant completions)
     * - lowercase -> canonical casing & frequency rank
     * - diacritic-folded map (instant umlaut/accent restoration across all 9 languages)
     * - SymSpell 1-delete hash table (O(1) fuzzy typo candidate lookup)
     * - (firstChar, lastChar) swipe buckets (30x faster glide decoding)
     */
    class VocabIndex(
        val words: List<String>,
        val lowerToCanonical: Map<String, String>,
        val frequencyRank: Map<String, Int>,
        val prefix1: Map<Char, List<String>>,
        val prefix2: Map<String, List<String>>,
        val foldedExact: Map<String, List<String>>,
        val foldedPrefix2: Map<String, List<String>>,
        val symSpell1Deletes: Map<String, List<String>>,
        val swipeBuckets: Map<Int, List<String>>
    ) {
        fun prefixMatches(lowerPrefix: String, limit: Int = 6): List<String> {
            if (lowerPrefix.isEmpty()) return emptyList()
            val bucket = if (lowerPrefix.length == 1) {
                prefix1[lowerPrefix[0]]
            } else {
                prefix2[lowerPrefix.substring(0, 2)]
            } ?: return emptyList()
            val out = ArrayList<String>(limit)
            for (word in bucket) {
                if (word.length > lowerPrefix.length && word.startsWith(lowerPrefix, ignoreCase = true)) {
                    out += word
                    if (out.size >= limit) break
                }
            }
            return out
        }

        fun symSpellCandidates(lowerQuery: String): Set<String> {
            val out = LinkedHashSet<String>(32)
            symSpell1Deletes[lowerQuery]?.let { out.addAll(it) }
            if (lowerQuery.length >= 3) {
                val sb = StringBuilder(lowerQuery.length - 1)
                for (i in lowerQuery.indices) {
                    sb.setLength(0)
                    sb.append(lowerQuery, 0, i)
                    sb.append(lowerQuery, i + 1, lowerQuery.length)
                    val del = sb.toString()
                    lowerToCanonical[del]?.let { out += it }
                    symSpell1Deletes[del]?.let { out.addAll(it) }
                }
            }
            return out
        }
    }

    private val vocabIndexCache = ConcurrentHashMap<String, VocabIndex>()

    fun indexFor(locale: String): VocabIndex {
        val base = KeyboardLocales.baseLang(locale)
        return vocabIndexCache.getOrPut(base) { buildVocabIndex(base, vocabularyFor(base)) }
    }

    fun foldDiacritics(raw: String, isGerman: Boolean = false): String {
        val sb = StringBuilder(raw.length + 4)
        for (i in raw.indices) {
            val ch = raw[i].lowercaseChar()
            when (ch) {
                'ä' -> if (isGerman) sb.append("ae") else sb.append('a')
                'ö' -> if (isGerman) sb.append("oe") else sb.append('o')
                'ü' -> if (isGerman) sb.append("ue") else sb.append('u')
                'ß' -> sb.append("ss")
                'á', 'à', 'â', 'ã', 'ą' -> sb.append('a')
                'é', 'è', 'ê', 'ë', 'ę' -> sb.append('e')
                'í', 'ì', 'î', 'ï', 'ı' -> sb.append('i')
                'ó', 'ò', 'ô', 'õ' -> sb.append('o')
                'ú', 'ù', 'û' -> sb.append('u')
                'ç', 'ć' -> sb.append('c')
                'ñ', 'ń' -> sb.append('n')
                'ś', 'ş', 'š' -> sb.append('s')
                'ğ' -> sb.append('g')
                'ł' -> sb.append('l')
                'ż', 'ź' -> sb.append('z')
                'ё' -> sb.append('е')
                'ά' -> sb.append('α')
                'έ' -> sb.append('ε')
                'ή' -> sb.append('η')
                'ί', 'ϊ', 'ΐ' -> sb.append('ι')
                'ό' -> sb.append('ο')
                'ύ', 'ϋ', 'ΰ' -> sb.append('υ')
                'ώ' -> sb.append('ω')
                'أ', 'إ', 'آ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val offensiveWords: Set<String> = setOf(
        // Compact DE/EN profanity & slur suppression list for suggestions/autocorrect/swipe
        "fuck", "fucking", "fucked", "fucker", "motherfucker", "shit", "shitty", "bullshit",
        "bitch", "bitches", "asshole", "bastard", "cunt", "dick", "dickhead", "cock", "pussy",
        "whore", "slut", "faggot", "nigger", "nigga", "retard", "retarded",
        "scheisse", "scheiße", "scheiss", "scheiß", "ficken", "gefickt", "fick", "fotze",
        "hurensohn", "hure", "schlampe", "wichser", "wichsen", "arschloch", "arsch", "spast",
        "spasti", "missgeburt", "drecksau", "pisser", "verpiss"
    )

    fun isOffensiveWord(word: String): Boolean = word.trim().lowercase() in offensiveWords

    fun hasSpecialDiacritic(s: String): Boolean {
        for (i in s.indices) {
            if (s[i].code > 127) return true
        }
        return false
    }

    private fun buildVocabIndex(baseLang: String, rawWords: List<String>): VocabIndex {
        val isGerman = baseLang == "de"
        val lowerToCanonical = HashMap<String, String>(rawWords.size * 2)
        val frequencyRank = HashMap<String, Int>(rawWords.size * 2)
        val prefix1 = HashMap<Char, ArrayList<String>>(32)
        val prefix2 = HashMap<String, ArrayList<String>>(256)
        val foldedExact = HashMap<String, ArrayList<String>>(128)
        val foldedPrefix2 = HashMap<String, ArrayList<String>>(128)
        val symSpell1Deletes = HashMap<String, ArrayList<String>>(rawWords.size * 4)
        val swipeBuckets = HashMap<Int, ArrayList<String>>(256)

        val uniqueWords = ArrayList<String>(rawWords.size)
        rawWords.forEachIndexed { idx, word ->
            val clean = word.trim()
            if (clean.isEmpty()) return@forEachIndexed
            val lower = clean.lowercase()
            if (lowerToCanonical.putIfAbsent(lower, clean) != null) return@forEachIndexed
            uniqueWords += clean
            frequencyRank[lower] = idx

            prefix1.getOrPut(lower[0]) { ArrayList(16) }.add(clean)
            if (lower.length >= 2) {
                prefix2.getOrPut(lower.substring(0, 2)) { ArrayList(8) }.add(clean)
                val firstBase = foldCharBase(lower[0])
                val lastBase = foldCharBase(lower[lower.length - 1])
                val bucketKey = (firstBase.code shl 16) or lastBase.code
                swipeBuckets.getOrPut(bucketKey) { ArrayList(8) }.add(clean)
            }

            if (hasSpecialDiacritic(lower)) {
                val folded = foldDiacritics(lower, isGerman)
                foldedExact.getOrPut(folded) { ArrayList(2) }.add(clean)
                if (folded.length >= 2) {
                    foldedPrefix2.getOrPut(folded.substring(0, 2)) { ArrayList(4) }.add(clean)
                }
            }

            if (lower.length in 3..20) {
                val sb = StringBuilder(lower.length - 1)
                for (i in lower.indices) {
                    sb.setLength(0)
                    sb.append(lower, 0, i)
                    sb.append(lower, i + 1, lower.length)
                    val del = sb.toString()
                    val list = symSpell1Deletes.getOrPut(del) { ArrayList(2) }
                    if (list.size < 8) list += clean
                }
            }
        }

        return VocabIndex(
            words = uniqueWords,
            lowerToCanonical = lowerToCanonical,
            frequencyRank = frequencyRank,
            prefix1 = prefix1,
            prefix2 = prefix2,
            foldedExact = foldedExact,
            foldedPrefix2 = foldedPrefix2,
            symSpell1Deletes = symSpell1Deletes,
            swipeBuckets = swipeBuckets
        )
    }

    internal fun foldCharBase(ch: Char): Char = when (ch.lowercaseChar()) {
        'ä', 'á', 'à', 'â', 'ã', 'ą' -> 'a'
        'ö', 'ó', 'ò', 'ô', 'õ' -> 'o'
        'ü', 'ú', 'ù', 'û' -> 'u'
        'é', 'è', 'ê', 'ë', 'ę' -> 'e'
        'í', 'ì', 'î', 'ï', 'ı' -> 'i'
        'ß', 'ś', 'ş', 'š' -> 's'
        'ç', 'ć' -> 'c'
        'ñ', 'ń' -> 'n'
        'ğ' -> 'g'
        'ł' -> 'l'
        'ż', 'ź' -> 'z'
        'ё' -> 'е'
        'ά' -> 'α'
        'έ' -> 'ε'
        'ή' -> 'η'
        'ί', 'ϊ', 'ΐ' -> 'ι'
        'ό' -> 'ο'
        'ύ', 'ϋ', 'ΰ' -> 'υ'
        'ώ' -> 'ω'
        'أ', 'إ', 'آ' -> 'ا'
        'ة' -> 'ه'
        'ى' -> 'ي'
        else -> ch.lowercaseChar()
    }

    private val bilingualTechAndEverydayLoanwords = setOf(
        "update", "updates", "updaten", "meeting", "meetings", "review", "reviews", "reviewen",
        "deploy", "deployen", "deployt", "deployed", "merge", "mergen", "gemergt",
        "commit", "committen", "push", "pushen", "pull", "pullen", "branch", "branches",
        "ticket", "tickets", "sprint", "sprints", "release", "releasen", "feature", "features",
        "bugfix", "hotfix", "debug", "debuggen", "feedback", "deadline", "deadlines",
        "call", "calls", "chat", "chatten", "stream", "streamen", "server", "cloud",
        "login", "logout", "backup", "setup", "download", "upload", "sync", "syncen",
        "workflow", "workflows", "roadmap", "milestone", "dashboard", "browser", "account",
        "newsletter", "podcast", "workout", "weekend", "online", "offline", "remote", "hybrid",
        "check", "checken", "fix", "fixen", "track", "tracken", "loggen", "crash", "crashen",
        "reboot", "rebooten", "posten", "liken", "sharen", "taggen", "scannen", "chillen",
        "cancel", "canceln", "forward", "reply", "draft", "template", "status", "issue", "issues",
        "refactor", "refactoring", "staging", "production", "pipeline", "config", "token",
        "cache", "patch", "widget", "scrollen", "swipen"
    )

    internal fun isKnownBilingualLoanword(lower: String): Boolean {
        if (lower in bilingualTechAndEverydayLoanwords) return true
        for (suffix in arrayOf("en", "te", "st", "t", "s")) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 4) {
                val stem = lower.substring(0, lower.length - suffix.length)
                if (stem in bilingualTechAndEverydayLoanwords) return true
            }
        }
        return false
    }

    fun containsStandardWord(word: String, locale: String): Boolean {
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return false
        val base = KeyboardLocales.baseLang(locale)
        val indices = linkedSetOf(base, "en", "de")
        fun matchesAny(candidate: String): Boolean =
            indices.any { indexFor(it).lowerToCanonical.containsKey(candidate) }
        if (matchesAny(lower)) return true
        for (suffix in INFLECTION_SUFFIXES) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 4) {
                if (matchesAny(lower.dropLast(suffix.length))) return true
            }
        }
        return false
    }

    private val INFLECTION_SUFFIXES = listOf("ing", "es", "en", "er", "ed", "s", "e", "n")

    fun isNeverAutoCapitalizeMidSentence(word: String, locale: String): Boolean {
        val base = KeyboardLocales.baseLang(locale)
        val lower = word.lowercase()
        return if (base == "de") lower in germanNeverAutoCapMidSentence else false
    }
}
