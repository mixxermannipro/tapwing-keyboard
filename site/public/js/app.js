import { TAPWING_CONFIG } from './site-config.js';
import { I18N_STRINGS } from './i18n.js';
import {
  evaluateInlineMath,
  expandTextShortcut,
  getSuggestions,
  applySuggestion,
  resolveDictationResult,
  clampKeyboardHeight,
  computeChecklistProgress,
  formatReleaseTag,
  getEvergreenYear,
  getLongPressChar,
  insertAtCursor,
  deleteAtCursor,
  getKeyboardLayoutMode,
} from './demo-engine.js';

const COLOR_MODE_KEY = 'tapwing-site-color-mode';
const CHECKLIST_KEY = 'tapwing-closed-test-steps';
const LONG_PRESS_DELAY_MS = 450;

const QWERTZ_ROWS = [
  [
    { k: '1' }, { k: '2' }, { k: '3' }, { k: '4' }, { k: '5' },
    { k: '6' }, { k: '7' }, { k: '8' }, { k: '9' }, { k: '0' },
  ],
  [
    { k: 'q', h: '%' }, { k: 'w', h: '\\' }, { k: 'e', h: '|' }, { k: 'r', h: '=' },
    { k: 't', h: '[' }, { k: 'z', h: ']' }, { k: 'u', h: 'ü' }, { k: 'i', h: '>' },
    { k: 'o', h: 'ö' }, { k: 'p', h: '}' },
  ],
  [
    { k: 'a', h: 'ä' }, { k: 's', h: 'ß' }, { k: 'd', h: '€' }, { k: 'f', h: '_' },
    { k: 'g', h: '&' }, { k: 'h', h: '-' }, { k: 'j', h: '+' }, { k: 'k', h: '(' },
    { k: 'l', h: ')' },
  ],
  [
    { k: 'SHIFT', label: '⇧', cls: 'kb-key-mod', aria: 'Umschalttaste' },
    { k: 'y', h: '*' }, { k: 'x', h: '"' }, { k: 'c', h: '\'' }, { k: 'v', h: ':' },
    { k: 'b', h: ';' }, { k: 'n', h: '!' }, { k: 'm', h: '?' },
    { k: 'BACKSPACE', label: '⌫', cls: 'kb-key-mod', aria: 'Löschen' },
  ],
  [
    { k: 'SYMBOLS', label: '?123', cls: 'kb-key-mod', aria: 'Zahlen und Symbole' },
    { k: ',' },
    { k: 'SPACE', label: 'Deutsch · QWERTZ', cls: 'kb-key-space', aria: 'Leertaste' },
    { k: '.' },
    { k: 'ENTER', label: '↵', cls: 'kb-key-action', aria: 'Zeilenumbruch' },
  ],
];

const QWERTY_ROWS = [
  [
    { k: '1' }, { k: '2' }, { k: '3' }, { k: '4' }, { k: '5' },
    { k: '6' }, { k: '7' }, { k: '8' }, { k: '9' }, { k: '0' },
  ],
  [
    { k: 'q', h: '%' }, { k: 'w', h: '\\' }, { k: 'e', h: '|' }, { k: 'r', h: '=' },
    { k: 't', h: '[' }, { k: 'y', h: '*' }, { k: 'u', h: 'ü' }, { k: 'i', h: '>' },
    { k: 'o', h: 'ö' }, { k: 'p', h: '}' },
  ],
  [
    { k: 'a', h: 'ä' }, { k: 's', h: 'ß' }, { k: 'd', h: '€' }, { k: 'f', h: '_' },
    { k: 'g', h: '&' }, { k: 'h', h: '-' }, { k: 'j', h: '+' }, { k: 'k', h: '(' },
    { k: 'l', h: ')' },
  ],
  [
    { k: 'SHIFT', label: '⇧', cls: 'kb-key-mod', aria: 'Shift' },
    { k: 'z', h: ']' }, { k: 'x', h: '"' }, { k: 'c', h: '\'' }, { k: 'v', h: ':' },
    { k: 'b', h: ';' }, { k: 'n', h: '!' }, { k: 'm', h: '?' },
    { k: 'BACKSPACE', label: '⌫', cls: 'kb-key-mod', aria: 'Backspace' },
  ],
  [
    { k: 'SYMBOLS', label: '?123', cls: 'kb-key-mod', aria: 'Numbers and symbols' },
    { k: ',' },
    { k: 'SPACE', label: 'English · QWERTY', cls: 'kb-key-space', aria: 'Spacebar' },
    { k: '.' },
    { k: 'ENTER', label: '↵', cls: 'kb-key-action', aria: 'New line' },
  ],
];

const SYMBOL_ROWS = [
  [
    { k: '1' }, { k: '2' }, { k: '3' }, { k: '4' }, { k: '5' },
    { k: '6' }, { k: '7' }, { k: '8' }, { k: '9' }, { k: '0' },
  ],
  [
    { k: 'ä' }, { k: 'ö' }, { k: 'ü' }, { k: 'ß' }, { k: '/' },
    { k: '*' }, { k: '+' }, { k: '-' }, { k: '=' }, { k: '€' },
  ],
  [
    { k: '@' }, { k: '#' }, { k: '&' }, { k: '_' }, { k: '(' },
    { k: ')' }, { k: '?' }, { k: '!' }, { k: ':' },
  ],
  [
    { k: 'ABC', label: 'ABC', cls: 'kb-key-mod', aria: 'Buchstaben' },
    { k: '„' }, { k: '“' }, { k: '%' }, { k: '•' }, { k: '—' }, { k: ';' }, { k: ',' },
    { k: 'BACKSPACE', label: '⌫', cls: 'kb-key-mod', aria: 'Löschen' },
  ],
  [
    { k: 'ABC', label: 'ABC', cls: 'kb-key-mod', aria: 'Zurück zu Buchstaben' },
    { k: ',' },
    { k: 'SPACE', label: 'Symbole & Rechner', cls: 'kb-key-space', aria: 'Leertaste' },
    { k: '.' },
    { k: 'ENTER', label: '↵', cls: 'kb-key-action', aria: 'Zeilenumbruch' },
  ],
];

const TOUR_SCREENS = {
  tippen: {
    webp: '/assets/screenshots/tippen.webp',
    jpg: '/assets/screenshots/tippen.jpg',
    alt: {
      de: 'Aktuelle dunkle Tapwing QWERTZ-Tastatur mit DE/EN-Leertaste und Wortvorschlägen',
      en: 'Tapwing dark QWERTZ keyboard with DE/EN spacebar and live word predictions',
    },
    caption: {
      de: 'Tippen & Wortvorschläge · QWERTZ mit DE/EN-Leertaste',
      en: 'Typing & Suggestions · QWERTZ with DE/EN spacebar',
    },
  },
  diktat: {
    webp: '/assets/screenshots/diktat.webp',
    jpg: '/assets/screenshots/diktat.jpg',
    alt: {
      de: 'Tapwing Einstellungen für Sprechen statt Tippen mit lokalen Sprachmodellen und Diktat-Bereinigung',
      en: 'Tapwing offline dictation settings with local speech models and cleanup',
    },
    caption: {
      de: 'Sprechen statt Tippen · Lokale Modelle & Bereinigung',
      en: 'Dictation Settings · On-device speech models & cleanup',
    },
  },
  werkzeuge: {
    webp: '/assets/screenshots/werkzeuge.webp',
    jpg: '/assets/screenshots/werkzeuge.jpg',
    alt: {
      de: 'Tapwing Einstellungen für Passwörter und Ausfüllen mit Android-Passwort-Manager, Inline-Autofill und Passkeys',
      en: 'Tapwing password and autofill settings with Android password manager, inline autofill, and passkeys',
    },
    caption: {
      de: 'Passwörter & Ausfüllen · Passkeys, Inline-Autofill & Manager-Status',
      en: 'Passwords & Autofill · Passkeys, inline autofill & manager status',
    },
  },
  themen: {
    webp: '/assets/screenshots/themen.webp',
    jpg: '/assets/screenshots/themen.jpg',
    alt: {
      de: 'Tapwing Design-Einstellungen mit Farbschemata wie Schiefer, Material You, AMOLED Dunkel und Glas-Modus',
      en: 'Tapwing design settings with color schemes such as Slate, Material You, AMOLED Dark, and Glass Mode',
    },
    caption: {
      de: 'Aussehen & Farben · Schiefer, Material You, AMOLED & Glas-Modus',
      en: 'Look & Colors · Slate, Material You, AMOLED & Glass Mode',
    },
  },
  zwischenablage: {
    webp: '/assets/screenshots/zwischenablage.webp',
    jpg: '/assets/screenshots/zwischenablage.jpg',
    alt: {
      de: 'Tapwing Einstellungen für kopierte Texte, automatisches Löschen und Einzelbild-OCR',
      en: 'Tapwing clipboard retention, auto-delete, and single-image OCR settings',
    },
    caption: {
      de: 'Kopierte Texte & OCR · Schutz, Aufbewahrung & Einzelbild-Scan',
      en: 'Clipboard & OCR · Protection, retention & single-image scan',
    },
  },
  schreibhilfe: {
    webp: '/assets/screenshots/schreibhilfe.webp',
    jpg: '/assets/screenshots/schreibhilfe.jpg',
    alt: {
      de: 'Tapwing Einstellungen für Schreibhilfe, Autokorrektur, Rechner und Alltagskürzel',
      en: 'Tapwing writing aid, autocorrect, calculator, and shortcut settings',
    },
    caption: {
      de: 'Schreibhilfe & Korrektur · Autokorrektur, Rechner & Inline-Autofill',
      en: 'Writing Aid & Corrections · Autocorrect, calculator & Inline Autofill',
    },
  },
};

function getPageLang() {
  return document.documentElement.lang === 'en' ? 'en' : 'de';
}

function getStrings() {
  return I18N_STRINGS[getPageLang()] || I18N_STRINGS.de;
}

function handleLegacyLangQuery() {
  try {
    const params = new URLSearchParams(window.location.search);
    const langParam = params.get('lang');
    const path = window.location.pathname;
    if (langParam === 'en' && (path === '/' || path === '/index.html')) {
      window.location.replace(`/en/${window.location.hash}`);
      return true;
    }
    if (langParam === 'de' && (path === '/en' || path === '/en/' || path === '/en/index.html')) {
      window.location.replace(`/${window.location.hash}`);
      return true;
    }
  } catch {
    // ignore URL restrictions
  }
  return false;
}

function getInitialColorMode() {
  const fromDom = document.documentElement.getAttribute('data-color-mode');
  if (fromDom === 'light' || fromDom === 'dark') return fromDom;
  try {
    const saved = localStorage.getItem(COLOR_MODE_KEY);
    if (saved === 'light' || saved === 'dark') return saved;
  } catch {
    // ignore storage errors
  }
  return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches
    ? 'dark'
    : 'light';
}

function applyFaviconMode(mode) {
  document.querySelectorAll('link[data-favicon]').forEach((link) => {
    link.media = link.dataset.favicon === mode ? 'all' : 'not all';
  });
}

function applyColorMode(mode) {
  const safe = mode === 'dark' ? 'dark' : 'light';
  const strings = getStrings();
  document.documentElement.setAttribute('data-color-mode', safe);
  try {
    localStorage.setItem(COLOR_MODE_KEY, safe);
  } catch {
    // ignore storage errors
  }
  applyFaviconMode(safe);
  document.querySelectorAll('[data-set-color-mode]').forEach((btn) => {
    btn.setAttribute('aria-pressed', String(btn.dataset.setColorMode === safe));
  });
  document.querySelectorAll('[data-header-theme-toggle]').forEach((btn) => {
    btn.textContent = safe === 'dark' ? strings.themeToLight : strings.themeToDark;
    btn.setAttribute('aria-pressed', String(safe === 'dark'));
    btn.setAttribute('aria-label', safe === 'dark' ? strings.themeAriaToLight : strings.themeAriaToDark);
  });
}

function initMobileDetailsNav() {
  const details = document.getElementById('mobile-nav-details');
  if (!details) return;
  details.querySelectorAll('a').forEach((link) => {
    link.addEventListener('click', () => {
      details.open = false;
    });
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && details.open) {
      details.open = false;
    }
  });
}

function syncConfigLinks() {
  const map = {
    'google-group': TAPWING_CONFIG.googleGroupUrl,
    'play-optin': TAPWING_CONFIG.playTestingOptInUrl,
    'play-store': TAPWING_CONFIG.playStoreListingUrl,
    'github-repo': TAPWING_CONFIG.githubRepoUrl,
    'github-releases': TAPWING_CONFIG.githubReleasesUrl,
    'github-latest': TAPWING_CONFIG.githubLatestReleaseUrl,
    'github-issues': TAPWING_CONFIG.githubIssuesUrl,
  };
  document.querySelectorAll('[data-config-link]').forEach((el) => {
    const key = el.getAttribute('data-config-link');
    if (key && map[key]) {
      el.setAttribute('href', map[key]);
    }
  });
}

function hydrateStaticMetadata() {
  const yearStr = String(getEvergreenYear());
  document.querySelectorAll('[data-current-year]').forEach((el) => {
    el.textContent = yearStr;
  });
  const label = formatReleaseTag(TAPWING_CONFIG.currentVersion, '');
  if (!label) return;
  document.querySelectorAll('[data-live-release]').forEach((el) => {
    el.textContent = `${label} · GitHub`;
  });
}

function initProductTour() {
  const stage = document.getElementById('tour-sticky-stage');
  const stageSource = document.getElementById('tour-stage-webp');
  const stageImg = document.getElementById('tour-stage-img');
  const stageCaption = document.getElementById('tour-stage-caption');
  const chapters = Array.from(document.querySelectorAll('[data-tour-chapter]'));
  if (!stage || !stageImg || chapters.length === 0) return;

  const lang = getPageLang();
  let activeKey = chapters[0].dataset.tourChapter;

  const activateChapter = (key) => {
    if (!key || key === activeKey && stageImg.dataset.loadedKey === key) {
      chapters.forEach((c) => c.classList.toggle('is-active', c.dataset.tourChapter === key));
      return;
    }
    const item = TOUR_SCREENS[key];
    if (!item) return;
    activeKey = key;
    chapters.forEach((c) => {
      const match = c.dataset.tourChapter === key;
      c.classList.toggle('is-active', match);
      c.setAttribute('aria-current', match ? 'step' : 'false');
    });

    const reducedMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const applySwap = () => {
      if (stageSource) stageSource.srcset = item.webp;
      stageImg.src = item.jpg;
      stageImg.alt = item.alt[lang] || item.alt.de;
      stageImg.dataset.loadedKey = key;
      if (stageCaption) {
        stageCaption.textContent = item.caption[lang] || item.caption.de;
      }
      stageImg.classList.remove('is-swapping');
    };

    if (reducedMotion) {
      applySwap();
    } else {
      stageImg.classList.add('is-swapping');
      window.setTimeout(applySwap, 90);
    }
  };

  chapters.forEach((chapter) => {
    chapter.addEventListener('click', () => activateChapter(chapter.dataset.tourChapter));
    chapter.addEventListener('focus', () => activateChapter(chapter.dataset.tourChapter));
    chapter.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ') {
        e.preventDefault();
        activateChapter(chapter.dataset.tourChapter);
      }
    });
  });

  if ('IntersectionObserver' in window) {
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            activateChapter(entry.target.dataset.tourChapter);
          }
        });
      },
      { rootMargin: '-32% 0px -48% 0px', threshold: 0.15 }
    );
    chapters.forEach((chapter) => observer.observe(chapter));
  }

  activateChapter(activeKey);
}

function initKeyboardPlayground() {
  const inputEl = document.getElementById('kb-editor-input');
  const statusEl = document.getElementById('kb-editor-status');
  const rowsEl = document.getElementById('kb-rows');
  const shellEl = document.getElementById('kb-shell');
  const chipEls = Array.from(document.querySelectorAll('[data-kb-chip]'));
  const heightSlider = document.getElementById('kb-height-slider');
  const heightReadout = document.getElementById('kb-height-readout');
  const micBtn = document.getElementById('kb-mic-btn');
  const undoBtn = document.getElementById('kb-undo-btn');

  if (!inputEl || !rowsEl || !shellEl) return;

  const lang = getPageLang();
  const strings = getStrings();
  let isShift = false;
  let isSymbols = false;
  const undoStack = [];

  const pushUndo = (prevVal) => {
    undoStack.push(prevVal);
    if (undoStack.length > 20) undoStack.shift();
    if (undoBtn) undoBtn.disabled = undoStack.length === 0;
  };

  const setStatus = (msg) => {
    if (statusEl) statusEl.textContent = msg;
  };

  const refreshSuggestions = () => {
    const list = getSuggestions(inputEl.value, lang);
    chipEls.forEach((chip, idx) => {
      const word = list[idx] || '';
      chip.textContent = word;
      chip.dataset.word = word;
    });
  };

  const setSelectionSafe = (cursorPos) => {
    if (typeof cursorPos !== 'number') return;
    try {
      inputEl.focus({ preventScroll: true });
      inputEl.setSelectionRange(cursorPos, cursorPos);
    } catch {
      // ignore selection restriction
    }
  };

  const applyValue = (nextVal, statusMsg = '', nextCursor = null) => {
    let val = nextVal;
    let note = statusMsg;
    let cursor = nextCursor;

    const math = evaluateInlineMath(val);
    if (math) {
      val = math.completedText;
      cursor = val.length;
      note = `${strings.calcPrefix}: ${math.expression} = ${math.result}`;
    } else {
      const shortcut = expandTextShortcut(val);
      if (shortcut.expanded) {
        val = shortcut.text;
        cursor = val.length;
        note = strings.shortcutExpanded;
      }
    }

    inputEl.value = val;
    if (cursor !== null) setSelectionSafe(cursor);
    if (note) setStatus(note);
    refreshSuggestions();
  };

  const getCursorBounds = () => {
    const len = inputEl.value.length;
    const start = Number.isInteger(inputEl.selectionStart) ? inputEl.selectionStart : len;
    const end = Number.isInteger(inputEl.selectionEnd) ? inputEl.selectionEnd : start;
    return { start, end };
  };

  const commitInsertedChar = (charToInsert, statusMsg) => {
    const prev = inputEl.value;
    const { start, end } = getCursorBounds();
    pushUndo(prev);
    const { text, cursor } = insertAtCursor(prev, start, end, charToInsert);
    applyValue(text, statusMsg, cursor);
    if (isShift) {
      isShift = false;
      renderRows();
    }
  };

  const handleVirtualKey = (key) => {
    const prev = inputEl.value;
    const { start, end } = getCursorBounds();

    if (key === 'SHIFT') {
      isShift = !isShift;
      renderRows();
      return;
    }
    if (key === 'SYMBOLS') {
      isSymbols = true;
      renderRows();
      return;
    }
    if (key === 'ABC') {
      isSymbols = false;
      renderRows();
      return;
    }
    if (key === 'BACKSPACE') {
      const deleted = deleteAtCursor(prev, start, end);
      if (!deleted.changed) return;
      pushUndo(prev);
      applyValue(deleted.text, strings.deletedUndoReady, deleted.cursor);
      return;
    }
    if (key === 'SPACE') {
      pushUndo(prev);
      const { text, cursor } = insertAtCursor(prev, start, end, ' ');
      applyValue(text, strings.predictionActive, cursor);
      return;
    }
    if (key === 'ENTER') {
      pushUndo(prev);
      const { text, cursor } = insertAtCursor(prev, start, end, '\n');
      applyValue(text, strings.newlineInserted, cursor);
      return;
    }

    const outChar = isShift && key.length === 1 ? key.toUpperCase() : key;
    commitInsertedChar(outChar, strings.typingLocal);
  };

  const renderRows = () => {
    const layoutMode = getKeyboardLayoutMode(lang);
    const activeRows = isSymbols
      ? SYMBOL_ROWS
      : layoutMode === 'qwerty'
        ? QWERTY_ROWS
        : QWERTZ_ROWS;

    rowsEl.innerHTML = '';

    activeRows.forEach((row) => {
      const rowDiv = document.createElement('div');
      rowDiv.className = 'kb-row';

      row.forEach((item) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = `kb-key ${item.cls || ''}`.trim();
        const isLetter = item.k.length === 1 && /[a-zäöüß]/.test(item.k);
        const displayChar = item.label || (isShift && isLetter ? item.k.toUpperCase() : item.k);

        btn.setAttribute(
          'aria-label',
          item.aria || (lang === 'en' ? `Key ${displayChar}` : `Taste ${displayChar}`)
        );
        btn.dataset.key = item.k;

        if (item.h && !isSymbols) {
          const hintSpan = document.createElement('span');
          hintSpan.className = 'hint';
          hintSpan.setAttribute('aria-hidden', 'true');
          hintSpan.textContent = item.h;
          btn.appendChild(hintSpan);
        }

        const labelSpan = document.createElement('span');
        labelSpan.textContent = displayChar;
        btn.appendChild(labelSpan);

        let holdTimer = null;
        let longPressFired = false;

        const clearHold = () => {
          if (holdTimer !== null) {
            window.clearTimeout(holdTimer);
            holdTimer = null;
          }
          btn.classList.remove('is-longpress');
        };

        if (item.h && !isSymbols) {
          btn.addEventListener('pointerdown', (e) => {
            if (e.button && e.button !== 0) return;
            longPressFired = false;
            clearHold();
            holdTimer = window.setTimeout(() => {
              holdTimer = null;
              const lpChar = getLongPressChar(item.k, isShift);
              if (!lpChar) return;
              longPressFired = true;
              btn.classList.add('is-longpress');
              commitInsertedChar(lpChar, strings.longPressInserted(lpChar));
              window.setTimeout(() => btn.classList.remove('is-longpress'), 180);
            }, LONG_PRESS_DELAY_MS);
          });

          btn.addEventListener('pointerup', clearHold);
          btn.addEventListener('pointerleave', clearHold);
          btn.addEventListener('pointercancel', clearHold);
        }

        btn.addEventListener('mousedown', (e) => e.preventDefault());
        btn.addEventListener('click', () => {
          if (longPressFired) {
            longPressFired = false;
            return;
          }
          handleVirtualKey(item.k);
        });
        rowDiv.appendChild(btn);
      });

      rowsEl.appendChild(rowDiv);
    });
  };

  chipEls.forEach((chip) => {
    chip.addEventListener('click', () => {
      const word = chip.dataset.word;
      if (!word) return;
      pushUndo(inputEl.value);
      const updated = applySuggestion(inputEl.value, word);
      applyValue(updated, strings.chipApplied(word), updated.length);
    });
  });

  if (undoBtn) {
    undoBtn.addEventListener('click', () => {
      if (undoStack.length === 0) return;
      const restored = undoStack.pop();
      inputEl.value = restored;
      undoBtn.disabled = undoStack.length === 0;
      setStatus(strings.undoRestored);
      refreshSuggestions();
    });
  }

  if (micBtn) {
    micBtn.addEventListener('click', () => {
      pushUndo(inputEl.value);
      const sample =
        lang === 'en'
          ? 'Hey team, let’s test Tapwing on Friday at 3:00 PM.'
          : 'Servus zusammen, testen wir Tapwing am Freitag um 15:00 Uhr!';
      applyValue(sample, strings.dictationSimulated, sample.length);
    });
  }

  document.querySelectorAll('[data-demo-action]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const action = btn.dataset.demoAction;
      pushUndo(inputEl.value);
      if (action === 'calc') {
        applyValue('24*7=', '', 5);
      } else if (action === 'date') {
        const sample = lang === 'en' ? 'Today: /date' : 'Heute: /datum';
        applyValue(sample, '', sample.length);
      } else if (action === 'bavarian') {
        const sample = 'Servus! I bin dahoam und hol a Brezn.';
        applyValue(sample, strings.bavarianActive, sample.length);
      } else if (action === 'clear') {
        applyValue('', strings.editorCleared, 0);
      }
    });
  });

  inputEl.addEventListener('input', () => applyValue(inputEl.value));

  document.querySelectorAll('[data-kb-theme-btn]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const theme = btn.dataset.kbThemeBtn;
      shellEl.setAttribute('data-kb-theme', theme);
      document.querySelectorAll('[data-kb-theme-btn]').forEach((b) => {
        b.setAttribute('aria-pressed', String(b === btn));
      });
    });
  });

  if (heightSlider && heightReadout) {
    const updateHeight = (raw) => {
      const clamped = clampKeyboardHeight(raw);
      heightReadout.textContent = `${clamped} %`;
      rowsEl.style.setProperty('--kb-scale', String(clamped / 100));
    };
    heightSlider.addEventListener('input', (e) => updateHeight(e.target.value));
    updateHeight(heightSlider.value);
  }

  renderRows();
  refreshSuggestions();
}

function initDictationStudio() {
  const rawEl = document.getElementById('dictation-raw');
  const outEl = document.getElementById('dictation-output');
  const metaEl = document.getElementById('dictation-out-label');
  const undoEditBtn = document.getElementById('voice-edit-undo');
  if (!rawEl || !outEl) return;

  const lang = getPageLang();
  const strings = getStrings();
  let scenarioIndex = 0;
  let mode = 'natural';
  let activeEdit = null;

  const render = () => {
    const res = resolveDictationResult({ lang, scenarioIndex, mode, voiceEdit: activeEdit });
    rawEl.textContent = lang === 'en' ? `“${res.scenario.spokenRaw}”` : `„${res.scenario.spokenRaw}“`;
    outEl.textContent = res.text;

    if (metaEl) {
      const modeNames = {
        verbatim: strings.modeVerbatim,
        natural: strings.modeNatural,
        concise: strings.modeConcise,
      };
      const editNote = activeEdit ? strings.voiceEditApplied : '';
      metaEl.textContent = `${modeNames[mode] || modeNames.natural}${editNote}`;
    }

    document.querySelectorAll('[data-dictation-mode]').forEach((b) => {
      b.setAttribute('aria-pressed', String(b.dataset.dictationMode === mode));
    });
    document.querySelectorAll('[data-dictation-scenario]').forEach((b) => {
      b.setAttribute('aria-pressed', String(Number(b.dataset.dictationScenario) === scenarioIndex));
    });
    document.querySelectorAll('[data-voice-edit]').forEach((b) => {
      b.setAttribute('aria-pressed', String(b.dataset.voiceEdit === activeEdit));
    });
    if (undoEditBtn) {
      undoEditBtn.hidden = !activeEdit;
    }
  };

  document.querySelectorAll('[data-dictation-mode]').forEach((btn) => {
    btn.addEventListener('click', () => {
      mode = btn.dataset.dictationMode;
      activeEdit = null;
      render();
    });
  });

  document.querySelectorAll('[data-dictation-scenario]').forEach((btn) => {
    btn.addEventListener('click', () => {
      scenarioIndex = Number(btn.dataset.dictationScenario) || 0;
      activeEdit = null;
      render();
    });
  });

  document.querySelectorAll('[data-voice-edit]').forEach((btn) => {
    btn.addEventListener('click', () => {
      activeEdit = btn.dataset.voiceEdit;
      render();
    });
  });

  if (undoEditBtn) {
    undoEditBtn.addEventListener('click', () => {
      activeEdit = null;
      render();
    });
  }

  render();
}

function initClosedTestChecklist() {
  const checkboxes = Array.from(document.querySelectorAll('[data-test-step]'));
  const readoutEl = document.getElementById('test-progress-readout');
  if (checkboxes.length === 0) return;

  const strings = getStrings();
  let saved = [];
  try {
    const raw = localStorage.getItem(CHECKLIST_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) saved = parsed;
    }
  } catch {
    saved = [];
  }

  const updateProgress = () => {
    const active = checkboxes.filter((cb) => cb.checked).map((cb) => cb.dataset.testStep);
    try {
      localStorage.setItem(CHECKLIST_KEY, JSON.stringify(active));
    } catch {
      // ignore
    }
    const progress = computeChecklistProgress(active);
    if (readoutEl) {
      readoutEl.textContent = strings.checklistProgress(
        progress.completedCount,
        progress.totalCount,
        progress.percent
      );
    }
  };

  checkboxes.forEach((cb) => {
    cb.checked = saved.includes(cb.dataset.testStep);
    cb.addEventListener('change', updateProgress);
  });

  updateProgress();
}

document.addEventListener('DOMContentLoaded', () => {
  if (handleLegacyLangQuery()) return;

  applyColorMode(getInitialColorMode());
  document.querySelectorAll('[data-set-color-mode]').forEach((btn) => {
    btn.addEventListener('click', () => applyColorMode(btn.dataset.setColorMode));
  });
  document.querySelectorAll('[data-header-theme-toggle]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const next = getInitialColorMode() === 'dark' ? 'light' : 'dark';
      applyColorMode(next);
    });
  });

  syncConfigLinks();
  hydrateStaticMetadata();
  initMobileDetailsNav();
  initProductTour();
  initKeyboardPlayground();
  initDictationStudio();
  initClosedTestChecklist();
});
