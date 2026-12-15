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
const LANG_STORAGE_KEY = 'tapwing-site-lang';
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

const GALLERY_SCREENS = {
  tippen: {
    src: '/assets/screenshots/tippen.jpg',
    alt: {
      de: 'Tapwing Tastatur mit deutschem QWERTZ-Kapsellayout, eigener Zahlenreihe und Wortvorschlägen',
      en: 'Tapwing keyboard showing German QWERTZ capsule layout, dedicated number row, and word suggestions',
    },
  },
  diktat: {
    src: '/assets/screenshots/diktat.jpg',
    alt: {
      de: 'Tapwing Diktat-Einstellungen im dunklen Lavendel-Modus mit Offline-Sprachmodellen',
      en: 'Tapwing dictation settings in dark lavender mode with offline speech models',
    },
  },
  werkzeuge: {
    src: '/assets/screenshots/werkzeuge.jpg',
    alt: {
      de: 'Tapwing Werkzeuge mit Schreibhilfe, Foto-Texterkennung, Text-Edit und Einhandmodus',
      en: 'Tapwing tools panel with writing helper, photo text recognition, text-edit pad, and one-handed mode',
    },
  },
  themen: {
    src: '/assets/screenshots/themen.jpg',
    alt: {
      de: 'Tapwing Design-Einstellungen mit Expressive Lavendel, Liquid Glass und Höhenregler',
      en: 'Tapwing theme settings with Expressive Lavender, Liquid Glass, and live height slider',
    },
  },
  zwischenablage: {
    src: '/assets/screenshots/zwischenablage.jpg',
    alt: {
      de: 'Tapwing Tastatur im Dark Mode mit geschütztem Zwischenablage-Vorschlag',
      en: 'Tapwing keyboard in dark mode with protected clipboard suggestion chip',
    },
  },
  schreibhilfe: {
    src: '/assets/screenshots/schreibhilfe.jpg',
    alt: {
      de: 'Tapwing Schreibhilfe-Einstellungen für lokale Offline-Regeln und optionale Anbieter',
      en: 'Tapwing writing helper settings for local offline rules and optional providers',
    },
  },
};

/* ==========================================================================
   Theme / Color Mode Persistence (shared across index + subpages)
   ========================================================================== */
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

function updateHeaderThemeToggleLabels(mode, lang = document.documentElement.lang || 'de') {
  const isEn = lang === 'en';
  const nextLabel =
    mode === 'dark'
      ? isEn ? 'Light' : 'Hell'
      : isEn ? 'Dark' : 'Dunkel';
  document.querySelectorAll('[data-header-theme-toggle]').forEach((btn) => {
    btn.textContent = nextLabel;
    btn.setAttribute('aria-pressed', String(mode === 'dark'));
    btn.setAttribute(
      'aria-label',
      mode === 'dark'
        ? isEn ? 'Switch to light mode' : 'Zum hellen Modus wechseln'
        : isEn ? 'Switch to dark mode' : 'Zum dunklen Modus wechseln'
    );
  });
}

function applyFaviconMode(mode) {
  // Keep the browser tab icon in sync with the active color mode:
  // light tile icon in light mode, dark tile icon in dark mode.
  document.querySelectorAll('link[data-favicon]').forEach((link) => {
    link.media = link.dataset.favicon === mode ? 'all' : 'not all';
  });
}

function applyColorMode(mode) {
  const safe = mode === 'dark' ? 'dark' : 'light';
  document.documentElement.setAttribute('data-color-mode', safe);
  try {
    localStorage.setItem(COLOR_MODE_KEY, safe);
  } catch {
    // ignore
  }
  applyFaviconMode(safe);
  document.querySelectorAll('[data-set-color-mode]').forEach((btn) => {
    btn.setAttribute('aria-pressed', String(btn.dataset.setColorMode === safe));
  });
  updateHeaderThemeToggleLabels(safe);
}

/* ==========================================================================
   Mobile Navigation Drawer
   ========================================================================== */
function initMobileNav() {
  const btn = document.getElementById('mobile-menu-btn');
  const drawer = document.getElementById('mobile-drawer');
  if (!btn || !drawer) return;

  btn.addEventListener('click', () => {
    const nextOpen = !drawer.classList.contains('is-open');
    drawer.classList.toggle('is-open', nextOpen);
    btn.setAttribute('aria-expanded', String(nextOpen));
  });

  drawer.querySelectorAll('a').forEach((link) => {
    link.addEventListener('click', () => {
      drawer.classList.remove('is-open');
      btn.setAttribute('aria-expanded', 'false');
    });
  });
}

/* ==========================================================================
   Config URL Synchronization
   ========================================================================== */
function syncConfigLinks() {
  const map = {
    'google-group': TAPWING_CONFIG.googleGroupUrl,
    'play-optin': TAPWING_CONFIG.playTestingOptInUrl,
    'play-store': TAPWING_CONFIG.playStoreListingUrl,
    'github-repo': TAPWING_CONFIG.githubRepoUrl,
    'github-releases': TAPWING_CONFIG.githubReleasesUrl,
    'github-issues': TAPWING_CONFIG.githubIssuesUrl,
  };
  document.querySelectorAll('[data-config-link]').forEach((el) => {
    const key = el.getAttribute('data-config-link');
    if (key && map[key]) {
      el.setAttribute('href', map[key]);
    }
  });
}

/* ==========================================================================
   Bilingual DE / EN Toggle with localStorage & URL Persistence
   ========================================================================== */
function getInitialLang() {
  const params = new URLSearchParams(window.location.search);
  const fromQuery = params.get('lang');
  if (fromQuery === 'en' || fromQuery === 'de') return fromQuery;
  try {
    const saved = localStorage.getItem(LANG_STORAGE_KEY);
    if (saved === 'en' || saved === 'de') return saved;
  } catch {
    // ignore
  }
  return 'de';
}

function initLanguageToggle(onLangChange) {
  let currentLang = getInitialLang();

  const applyLang = (lang, { persist = true } = {}) => {
    currentLang = lang === 'en' ? 'en' : 'de';
    document.documentElement.lang = currentLang;
    const dict = I18N_STRINGS[currentLang] || I18N_STRINGS.de;

    if (dict['doc.title'] && document.getElementById('kb-editor-input')) {
      document.title = dict['doc.title'];
    }

    document.querySelectorAll('[data-i18n]').forEach((node) => {
      const key = node.getAttribute('data-i18n');
      if (key && dict[key]) {
        node.textContent = dict[key];
      }
    });

    document.querySelectorAll('[data-i18n-placeholder]').forEach((node) => {
      const key = node.getAttribute('data-i18n-placeholder');
      if (key && dict[key]) {
        node.setAttribute('placeholder', dict[key]);
      }
    });

    document.querySelectorAll('[data-set-lang]').forEach((btn) => {
      btn.setAttribute('aria-pressed', String(btn.dataset.setLang === currentLang));
    });

    updateHeaderThemeToggleLabels(getInitialColorMode(), currentLang);

    if (persist) {
      try {
        localStorage.setItem(LANG_STORAGE_KEY, currentLang);
      } catch {
        // ignore
      }
      try {
        const url = new URL(window.location.href);
        if (currentLang === 'en') {
          url.searchParams.set('lang', 'en');
        } else {
          url.searchParams.delete('lang');
        }
        window.history.replaceState({}, '', url.toString());
      } catch {
        // ignore history restrictions
      }
    }

    if (onLangChange) onLangChange(currentLang);
  };

  document.querySelectorAll('[data-set-lang]').forEach((btn) => {
    btn.addEventListener('click', () => applyLang(btn.dataset.setLang, { persist: true }));
  });

  if (currentLang === 'en') {
    applyLang('en', { persist: false });
  } else {
    document.querySelectorAll('[data-set-lang]').forEach((btn) => {
      btn.setAttribute('aria-pressed', String(btn.dataset.setLang === 'de'));
    });
  }

  return () => currentLang;
}

/* ==========================================================================
   Live Interactive Tapwing Expressive Keyboard Playground
   ========================================================================== */
function initKeyboardPlayground(getLang) {
  const inputEl = document.getElementById('kb-editor-input');
  const statusEl = document.getElementById('kb-editor-status');
  const rowsEl = document.getElementById('kb-rows');
  const shellEl = document.getElementById('kb-shell');
  const chipEls = Array.from(document.querySelectorAll('[data-kb-chip]'));
  const heightSlider = document.getElementById('kb-height-slider');
  const heightReadout = document.getElementById('kb-height-readout');
  const micBtn = document.getElementById('kb-mic-btn');
  const undoBtn = document.getElementById('kb-undo-btn');

  if (!inputEl || !rowsEl || !shellEl) return null;

  let isShift = false;
  let isSymbols = false;
  let undoStack = [];

  const pushUndo = (prevVal) => {
    undoStack.push(prevVal);
    if (undoStack.length > 20) undoStack.shift();
    if (undoBtn) undoBtn.disabled = undoStack.length === 0;
  };

  const setStatus = (msg) => {
    if (statusEl) statusEl.textContent = msg;
  };

  const refreshSuggestions = () => {
    const lang = getLang();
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
      // ignore focus/selection restrictions
    }
  };

  const applyValue = (nextVal, statusMsg = '', nextCursor = null) => {
    let val = nextVal;
    let note = statusMsg;
    let cursor = nextCursor;

    // 1. Check inline calculator (24*7= -> 168)
    const math = evaluateInlineMath(val);
    if (math) {
      val = math.completedText;
      cursor = val.length;
      note =
        getLang() === 'en'
          ? `Inline calculator: ${math.expression} = ${math.result}`
          : `Inline-Rechner: ${math.expression} = ${math.result}`;
    } else {
      // 2. Check dynamic shortcuts (/datum, /zeit, /date, /time)
      const shortcut = expandTextShortcut(val);
      if (shortcut.expanded) {
        val = shortcut.text;
        cursor = val.length;
        note = getLang() === 'en' ? 'Shortcut expanded locally' : 'Textkürzel lokal erweitert';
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

  const renderRows = () => {
    const lang = getLang();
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

        // Long-press support for umlauts (a/o/u/s -> ä/ö/ü/ß) & secondary hint characters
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
              commitInsertedChar(
                lpChar,
                getLang() === 'en'
                  ? `Long-press inserted “${lpChar}”`
                  : `Long-Press: „${lpChar}“ eingefügt`
              );
              window.setTimeout(() => btn.classList.remove('is-longpress'), 180);
            }, LONG_PRESS_DELAY_MS);
          });

          btn.addEventListener('pointerup', clearHold);
          btn.addEventListener('pointerleave', clearHold);
          btn.addEventListener('pointercancel', clearHold);
        }

        // Keep caret intact in textarea while clicking virtual keys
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
      applyValue(
        deleted.text,
        getLang() === 'en' ? 'Deleted · 1-Tap Undo ready' : 'Gelöscht · 1-Tap-Undo bereit',
        deleted.cursor
      );
      return;
    }

    if (key === 'SPACE') {
      pushUndo(prev);
      const { text, cursor } = insertAtCursor(prev, start, end, ' ');
      applyValue(
        text,
        getLang() === 'en' ? 'Local prediction active' : 'Lokale Wortvorhersage aktiv',
        cursor
      );
      return;
    }

    if (key === 'ENTER') {
      pushUndo(prev);
      const { text, cursor } = insertAtCursor(prev, start, end, '\n');
      applyValue(
        text,
        getLang() === 'en' ? 'New line inserted locally' : 'Zeilenumbruch lokal eingefügt',
        cursor
      );
      return;
    }

    const outChar = isShift && key.length === 1 ? key.toUpperCase() : key;
    commitInsertedChar(
      outChar,
      getLang() === 'en' ? '100% on-device typing' : '100 % lokales Tippen'
    );
  };

  chipEls.forEach((chip) => {
    chip.addEventListener('click', () => {
      const word = chip.dataset.word;
      if (!word) return;
      pushUndo(inputEl.value);
      const updated = applySuggestion(inputEl.value, word);
      applyValue(
        updated,
        getLang() === 'en' ? `Inserted “${word}”` : `„${word}“ übernommen`,
        updated.length
      );
    });
  });

  if (undoBtn) {
    undoBtn.addEventListener('click', () => {
      if (undoStack.length === 0) return;
      const restored = undoStack.pop();
      inputEl.value = restored;
      undoBtn.disabled = undoStack.length === 0;
      setStatus(getLang() === 'en' ? '1-Tap Undo restored' : '1-Tap-Undo wiederhergestellt');
      refreshSuggestions();
    });
  }

  if (micBtn) {
    micBtn.addEventListener('click', () => {
      pushUndo(inputEl.value);
      const sample =
        getLang() === 'en'
          ? 'Hey team, let’s test Tapwing on Friday at 3:00 PM.'
          : 'Servus zusammen, testen wir Tapwing am Freitag um 15:00 Uhr!';
      applyValue(
        sample,
        getLang() === 'en'
          ? 'Offline dictation cleaned (0.41 ms rules)'
          : 'Offline-Diktat bereinigt (0,41 ms Regeln)',
        sample.length
      );
    });
  }

  // Quick interactive demo buttons (24*7=, /datum, Bairisch, Clear)
  document.querySelectorAll('[data-demo-action]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const action = btn.dataset.demoAction;
      pushUndo(inputEl.value);
      if (action === 'calc') {
        applyValue('24*7=', '', 5);
      } else if (action === 'date') {
        const sample = getLang() === 'en' ? 'Today: /date' : 'Heute: /datum';
        applyValue(sample, '', sample.length);
      } else if (action === 'bavarian') {
        const sample = 'Servus! I bin dahoam und hol a Brezn.';
        applyValue(
          sample,
          getLang() === 'en' ? 'Bavarian vocabulary active' : 'Bairisch-Vokabular aktiv',
          sample.length
        );
      } else if (action === 'clear') {
        applyValue('', getLang() === 'en' ? 'Editor cleared' : 'Eingabe geleert', 0);
      }
    });
  });

  inputEl.addEventListener('input', () => {
    applyValue(inputEl.value);
  });

  // Live Keyboard Theme Picker (Lavender, Slate, Cobalt, AMOLED, Material You, Liquid Glass)
  document.querySelectorAll('[data-kb-theme-btn]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const theme = btn.dataset.kbThemeBtn;
      shellEl.setAttribute('data-kb-theme', theme);
      document.querySelectorAll('[data-kb-theme-btn]').forEach((b) => {
        b.setAttribute('aria-pressed', String(b === btn));
      });
    });
  });

  // Live Height Slider (75% - 135%)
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
  return {
    onLangChange: () => {
      renderRows();
      refreshSuggestions();
    },
  };
}

/* ==========================================================================
   Intent-Based Dictation & Voice Editing Interactive Studio
   ========================================================================== */
function initDictationStudio(getLang) {
  const rawEl = document.getElementById('dictation-raw');
  const outEl = document.getElementById('dictation-output');
  const metaEl = document.getElementById('dictation-out-label');
  const undoEditBtn = document.getElementById('voice-edit-undo');

  if (!rawEl || !outEl) return null;

  let scenarioIndex = 0;
  let mode = 'natural';
  let activeEdit = null;

  const render = () => {
    const lang = getLang();
    const res = resolveDictationResult({ lang, scenarioIndex, mode, voiceEdit: activeEdit });
    rawEl.textContent =
      lang === 'en' ? `“${res.scenario.spokenRaw}”` : `„${res.scenario.spokenRaw}“`;
    outEl.textContent = res.text;

    if (metaEl) {
      const modeNames = {
        verbatim: lang === 'en' ? 'Output · Verbatim' : 'Ergebnis · Wortwörtlich',
        natural: lang === 'en' ? 'Output · Smart Cleanup (0.41 ms)' : 'Ergebnis · Intelligent bereinigt (0,41 ms)',
        concise: lang === 'en' ? 'Output · Concise' : 'Ergebnis · Prägnant & kompakt',
      };
      const editNote = activeEdit
        ? lang === 'en'
          ? ' · Voice Edit applied'
          : ' · Sprachbearbeitung angewendet'
        : '';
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
  return { render };
}

/* ==========================================================================
   Real Tapwing Screenshot Gallery (WAI-ARIA Tabs + Keyboard Navigation)
   ========================================================================== */
function initScreenshotGallery(getLang) {
  const imgEl = document.getElementById('gallery-active-img');
  const panelEl = document.getElementById('gallery-panel');
  const tabs = Array.from(document.querySelectorAll('[data-gallery-key]'));
  if (!imgEl || tabs.length === 0) return null;

  let activeKey = tabs[0].dataset.galleryKey;

  const activateTab = (tab, { focus = false, animate = true } = {}) => {
    const key = tab.dataset.galleryKey;
    const item = GALLERY_SCREENS[key];
    if (!item) return;

    activeKey = key;
    const lang = getLang();
    const altText = item.alt[lang] || item.alt.de;

    tabs.forEach((t) => {
      const selected = t === tab;
      t.setAttribute('aria-selected', String(selected));
      t.setAttribute('tabindex', selected ? '0' : '-1');
    });

    if (panelEl && tab.id) {
      panelEl.setAttribute('aria-labelledby', tab.id);
    }

    if (focus) tab.focus();

    if (!animate) {
      imgEl.src = item.src;
      imgEl.alt = altText;
      return;
    }

    imgEl.style.opacity = '0.35';
    imgEl.style.transform = 'scale(0.98)';
    window.setTimeout(() => {
      imgEl.src = item.src;
      imgEl.alt = altText;
      imgEl.style.opacity = '1';
      imgEl.style.transform = 'scale(1)';
    }, 110);
  };

  tabs.forEach((tab, idx) => {
    tab.setAttribute('tabindex', idx === 0 ? '0' : '-1');

    tab.addEventListener('click', () => activateTab(tab, { focus: false, animate: true }));

    tab.addEventListener('keydown', (e) => {
      let nextIndex = null;
      if (e.key === 'ArrowDown' || e.key === 'ArrowRight') {
        nextIndex = (idx + 1) % tabs.length;
      } else if (e.key === 'ArrowUp' || e.key === 'ArrowLeft') {
        nextIndex = (idx - 1 + tabs.length) % tabs.length;
      } else if (e.key === 'Home') {
        nextIndex = 0;
      } else if (e.key === 'End') {
        nextIndex = tabs.length - 1;
      }

      if (nextIndex !== null) {
        e.preventDefault();
        activateTab(tabs[nextIndex], { focus: true, animate: true });
      }
    });
  });

  return {
    syncLang: () => {
      const item = GALLERY_SCREENS[activeKey];
      if (!item) return;
      const lang = getLang();
      imgEl.alt = item.alt[lang] || item.alt.de;
    },
  };
}

/* ==========================================================================
   3-Step Closed Google Play Test Checklist (Persisted in localStorage)
   ========================================================================== */
function initClosedTestChecklist(getLang) {
  const checkboxes = Array.from(document.querySelectorAll('[data-test-step]'));
  const readoutEl = document.getElementById('test-progress-readout');
  if (checkboxes.length === 0) return null;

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
      readoutEl.textContent =
        getLang() === 'en'
          ? `${progress.completedCount} / ${progress.totalCount} steps completed (${progress.percent}%)`
          : `${progress.completedCount} / ${progress.totalCount} Schritte erledigt (${progress.percent} %)`;
    }
  };

  checkboxes.forEach((cb) => {
    cb.checked = saved.includes(cb.dataset.testStep);
    cb.addEventListener('change', updateProgress);
  });

  updateProgress();
  return { updateProgress };
}

/* ==========================================================================
   Accessible FAQ Accordion
   ========================================================================== */
function initFaqAccordion() {
  const triggers = Array.from(document.querySelectorAll('.faq-trigger'));
  triggers.forEach((btn) => {
    btn.addEventListener('click', () => {
      const panelId = btn.getAttribute('aria-controls');
      const panel = panelId ? document.getElementById(panelId) : null;
      if (!panel) return;
      const expanded = btn.getAttribute('aria-expanded') === 'true';
      btn.setAttribute('aria-expanded', String(!expanded));
      panel.hidden = expanded;
    });
  });
}

/* ==========================================================================
   Subtle Scroll Choreography (Zero-Latency: Immediate visibility fallback)
   ========================================================================== */
function initScrollReveal() {
  if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    return;
  }
  const nodes = Array.from(document.querySelectorAll('[data-reveal]'));
  if (!('IntersectionObserver' in window) || nodes.length === 0) return;

  const observer = new IntersectionObserver(
    (entries) => {
      entries.forEach((entry) => {
        if (entry.isIntersecting) {
          entry.target.classList.add('is-visible');
          observer.unobserve(entry.target);
        }
      });
    },
    { threshold: 0.08, rootMargin: '0px 0px -30px 0px' }
  );

  nodes.forEach((node) => {
    const rect = node.getBoundingClientRect();
    if (rect.top < window.innerHeight * 0.95) {
      node.classList.add('is-visible');
    } else {
      node.classList.add('reveal-ready');
      observer.observe(node);
    }
  });
}

/* ==========================================================================
   Static Metadata Hydration (Zero Third-Party Network Requests)
   ========================================================================== */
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

/* ==========================================================================
   Bootstrap
   ========================================================================== */
document.addEventListener('DOMContentLoaded', () => {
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
  initMobileNav();

  let kbApi = null;
  let dictationApi = null;
  let galleryApi = null;
  let checklistApi = null;

  const getLang = initLanguageToggle(() => {
    if (kbApi) kbApi.onLangChange();
    if (dictationApi) dictationApi.render();
    if (galleryApi) galleryApi.syncLang();
    if (checklistApi) checklistApi.updateProgress();
  });

  kbApi = initKeyboardPlayground(getLang);
  dictationApi = initDictationStudio(getLang);
  galleryApi = initScreenshotGallery(getLang);
  checklistApi = initClosedTestChecklist(getLang);
  initFaqAccordion();
  initScrollReveal();
});
