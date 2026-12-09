/**
 * Pure, decoupled interactive engine for the Tapwing Material 3 Expressive
 * keyboard & intent-based dictation playground.
 */

export const GERMAN_SUGGESTIONS = [
  'Tapwing',
  'Tastatur',
  'Datenschutz',
  'Offline',
  'Diktat',
  'Schnell',
  'Servus',
  'Griaß di',
  'dahoam',
  'bisserl',
  'Semmel',
  'Brezn',
  'Schreibhilfe',
  'Material',
  'Expressive',
  'Android',
  'Zwischenablage',
  'Wörterbuch',
  'Inkognito',
  'Bairisch',
  'Hallo',
  'Heute',
  'Treffen',
  'Morgen',
  'Perfekt',
  'Danke',
  'Super',
  'Gerne',
  'Einfach',
  'Sicher',
];

export const ENGLISH_SUGGESTIONS = [
  'Tapwing',
  'Keyboard',
  'Privacy',
  'Offline',
  'Dictation',
  'Expressive',
  'Android',
  'Clipboard',
  'Dictionary',
  'Incognito',
  'Fast',
  'Clean',
  'Local',
  'Hello',
  'Thanks',
  'Meeting',
  'Tomorrow',
  'Great',
];

export const NEXT_WORD_MAP = {
  ich: ['bin', 'habe', 'komme'],
  servus: ['miteinander', 'wie', 'dahoam'],
  hallo: ['zusammen', 'wie', 'danke'],
  tapwing: ['läuft', 'bleibt', 'ist'],
  guten: ['Morgen', 'Tag', 'Abend'],
  vielen: ['Dank', 'Grüße', 'Erfolg'],
  hello: ['there', 'everyone', 'world'],
  privacy: ['first', 'local', 'always'],
};

export const DICTATION_SCENARIOS = {
  de: [
    {
      id: 'meeting-bavarian',
      label: 'Alltag & Selbstkorrektur',
      spokenRaw:
        'Ähm servus Anna, i hob grad gschaut, treffen wir uns am Donnerstag, nein warte, lieber am Freitag um 15 Uhr im Café, bring bitte die Präsentation und die Notizen mit.',
      outputs: {
        verbatim:
          'Ähm servus Anna, i hob grad gschaut, treffen wir uns am Donnerstag, nein warte, lieber am Freitag um 15 Uhr im Café, bring bitte die Präsentation und die Notizen mit.',
        natural:
          'Servus Anna, ich habe gerade geschaut: Treffen wir uns am Freitag um 15:00 Uhr im Café? Bring bitte mit:\n• Präsentation\n• Notizen',
        concise:
          'Servus Anna, treffen wir uns Freitag 15:00 Uhr im Café? Bitte Präsentation und Notizen mitbringen.',
      },
      voiceEdits: {
        professional:
          'Guten Tag Anna, passt für dich ein Treffen am Freitag um 15:00 Uhr im Café? Bringe gerne die Präsentation und deine Notizen mit.',
        emoji:
          'Servus Anna, treffen wir uns am Freitag um 15:00 Uhr im Café? ☕ Bring bitte Präsentation und Notizen mit!',
        shiftTime:
          'Servus Anna, ich habe gerade geschaut: Treffen wir uns am Montag um 10:00 Uhr im Café? Bring bitte Präsentation und Notizen mit.',
      },
    },
    {
      id: 'bavarian-casual',
      label: 'Bairisch-Dialekt-Modus',
      spokenRaw:
        'Mei, i hob heit a bisserl wenig Zeit, ois guad, mia san um sechse dahoam und holen noch a Brezn und zwoa Semmeln.',
      outputs: {
        verbatim:
          'Mei, i hob heit a bisserl wenig Zeit, ois guad, mia san um sechse dahoam und holen noch a Brezn und zwoa Semmeln.',
        natural:
          'Ich habe heute ein bisschen wenig Zeit, alles gut — wir sind um 18:00 Uhr zu Hause und holen noch eine Brezn und zwei Semmeln.',
        concise:
          'Heute wenig Zeit, alles gut: 18:00 Uhr daheim, bringen Brezn und zwei Semmeln mit.',
      },
      voiceEdits: {
        professional:
          'Ich habe heute leider nur wenig Zeit, es passt aber alles. Wir sind um 18:00 Uhr zurück und bringen frisches Gebäck mit.',
        emoji:
          'Heute ein bisschen wenig Zeit, alles gut — wir sind um 18:00 Uhr daheim und holen Brezn & Semmeln 🥨',
        shiftTime:
          'Ich habe heute ein bisschen wenig Zeit, alles gut — wir sind um 19:30 Uhr zu Hause und holen noch eine Brezn und zwei Semmeln.',
      },
    },
  ],
  en: [
    {
      id: 'meeting-en',
      label: 'Self-Correction & Bullets',
      spokenRaw:
        'Um hey Sam, let us meet on Thursday, wait no, make it Friday at 3 pm at the studio, please bring the prototype and the test notes.',
      outputs: {
        verbatim:
          'Um hey Sam, let us meet on Thursday, wait no, make it Friday at 3 pm at the studio, please bring the prototype and the test notes.',
        natural:
          'Hey Sam, let’s meet on Friday at 3:00 PM at the studio. Please bring:\n• Prototype\n• Test notes',
        concise:
          'Hey Sam, Friday 3:00 PM at the studio — please bring the prototype and test notes.',
      },
      voiceEdits: {
        professional:
          'Hello Sam, would Friday at 3:00 PM at the studio work for you? Please bring the prototype and test notes.',
        emoji:
          'Hey Sam, let’s meet Friday at 3:00 PM at the studio! 🚀 Please bring the prototype and test notes.',
        shiftTime:
          'Hey Sam, let’s meet on Monday at 10:00 AM at the studio. Please bring the prototype and test notes.',
      },
    },
  ],
};

/**
 * Safely evaluates simple inline arithmetic ending in '=' (e.g. "24*7=" -> "168").
 * Supports +, -, *, /, ×, ÷ and decimal points with strict tokenization (no eval).
 */
export function evaluateInlineMath(input) {
  if (typeof input !== 'string' || !input.endsWith('=')) {
    return null;
  }

  const exprMatch = input.match(/(\d+(?:[.,]\d+)?(?:\s*[+\-*/×÷]\s*\d+(?:[.,]\d+)?)+)=$/);
  if (!exprMatch) {
    return null;
  }

  const rawExpr = exprMatch[1].replace(/,/g, '.').replace(/×/g, '*').replace(/÷/g, '/');
  const tokens = rawExpr.match(/\d+(?:\.\d+)?|[+\-*/]/g);
  if (!tokens || tokens.length < 3) {
    return null;
  }

  // First pass: * and /
  const mdStack = [Number(tokens[0])];
  for (let i = 1; i < tokens.length; i += 2) {
    const op = tokens[i];
    const rhs = Number(tokens[i + 1]);
    if (!Number.isFinite(rhs)) return null;
    if (op === '*') {
      mdStack[mdStack.length - 1] *= rhs;
    } else if (op === '/') {
      if (rhs === 0) return null;
      mdStack[mdStack.length - 1] /= rhs;
    } else {
      mdStack.push(op, rhs);
    }
  }

  // Second pass: + and -
  let result = mdStack[0];
  for (let i = 1; i < mdStack.length; i += 2) {
    const op = mdStack[i];
    const rhs = mdStack[i + 1];
    result = op === '+' ? result + rhs : result - rhs;
  }

  if (!Number.isFinite(result)) {
    return null;
  }

  const formatted = Number.isInteger(result)
    ? String(result)
    : String(Number(result.toFixed(4)));

  return {
    expression: exprMatch[1].trim(),
    result: formatted,
    completedText: `${input}${formatted}`,
  };
}

/**
 * Expands dynamic Tapwing text shortcuts like /datum, /zeit, /date, /time.
 */
export function expandTextShortcut(text, now = new Date()) {
  if (typeof text !== 'string') return { text: '', expanded: false };
  const pad = (n) => String(n).padStart(2, '0');
  const dateDe = `${pad(now.getDate())}.${pad(now.getMonth() + 1)}.${now.getFullYear()}`;
  const timeStr = `${pad(now.getHours())}:${pad(now.getMinutes())}`;

  let updated = text;
  let expanded = false;

  const replacements = [
    ['/datum', dateDe],
    ['/date', `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`],
    ['/zeit', `${timeStr} Uhr`],
    ['/time', timeStr],
  ];

  for (const [token, value] of replacements) {
    if (updated.toLowerCase().endsWith(token)) {
      updated = updated.slice(0, updated.length - token.length) + value;
      expanded = true;
      break;
    }
  }

  return { text: updated, expanded };
}

/**
 * Computes 3 crisp suggestion chips based on the current editor text and language.
 */
export function getSuggestions(text, lang = 'de') {
  const pool = lang === 'en' ? ENGLISH_SUGGESTIONS : GERMAN_SUGGESTIONS;
  const trimmed = typeof text === 'string' ? text : '';

  // Check if user just typed a space -> next-word prediction
  if (trimmed.length === 0) {
    return lang === 'en' ? ['Tapwing', 'Privacy', 'Offline'] : ['Servus', 'Tapwing', 'Offline'];
  }

  if (/\s$/.test(trimmed)) {
    const words = trimmed.trim().split(/\s+/);
    const prev = (words[words.length - 1] || '').toLowerCase().replace(/[.,!?]/g, '');
    if (NEXT_WORD_MAP[prev]) {
      return NEXT_WORD_MAP[prev].slice(0, 3);
    }
    return lang === 'en' ? ['fast', 'local', 'offline'] : ['ist', 'läuft', 'lokal'];
  }

  const lastToken = trimmed.split(/\s+/).pop() || '';
  const lower = lastToken.toLowerCase();

  if (lower.startsWith('/')) {
    return lang === 'en' ? ['/date', '/time', 'Tapwing'] : ['/datum', '/zeit', 'Servus'];
  }

  const startsWith = pool.filter((w) => w.toLowerCase().startsWith(lower));
  const includes = pool.filter(
    (w) => !w.toLowerCase().startsWith(lower) && w.toLowerCase().includes(lower)
  );
  const combined = [...startsWith, ...includes, ...pool].filter(
    (val, idx, arr) => arr.indexOf(val) === idx
  );

  return combined.slice(0, 3);
}

/**
 * Applies a chosen suggestion chip cleanly to the current editor text.
 */
export function applySuggestion(currentText, suggestion) {
  const base = typeof currentText === 'string' ? currentText : '';
  if (base.length === 0 || /\s$/.test(base)) {
    return `${base}${suggestion} `;
  }
  const lastSpace = base.lastIndexOf(' ');
  const prefix = lastSpace === -1 ? '' : base.slice(0, lastSpace + 1);
  return `${prefix}${suggestion} `;
}

/**
 * Resolves the dictation output for a scenario, mode, and optional voice edit action.
 */
export function resolveDictationResult({
  lang = 'de',
  scenarioIndex = 0,
  mode = 'natural',
  voiceEdit = null,
} = {}) {
  const list = DICTATION_SCENARIOS[lang] || DICTATION_SCENARIOS.de;
  const scenario = list[scenarioIndex % list.length];
  if (voiceEdit && scenario.voiceEdits[voiceEdit]) {
    return {
      scenario,
      text: scenario.voiceEdits[voiceEdit],
      activeEdit: voiceEdit,
    };
  }
  const safeMode = scenario.outputs[mode] ? mode : 'natural';
  return {
    scenario,
    text: scenario.outputs[safeMode],
    activeEdit: null,
  };
}

/**
 * Clamps keyboard height percentage to Tapwing's exact app range (75% - 135%).
 */
export function clampKeyboardHeight(value) {
  const num = Number(value);
  if (!Number.isFinite(num)) return 100;
  return Math.min(135, Math.max(75, Math.round(num)));
}

/**
 * Computes closed-testing checklist completion state cleanly.
 */
export function computeChecklistProgress(completedSteps = []) {
  const validIds = ['step-group', 'step-optin', 'step-install'];
  const unique = validIds.filter((id) => completedSteps.includes(id));
  return {
    completedCount: unique.length,
    totalCount: validIds.length,
    percent: Math.round((unique.length / validIds.length) * 100),
    isComplete: unique.length === validIds.length,
  };
}

/**
 * Formats a GitHub release tag (e.g. "v3.1.0" or "2.9.6") into a clean display label,
 * falling back to a timeless evergreen string when offline or unavailable.
 */
export function formatReleaseTag(tagName, fallback = 'Aktuelles Release') {
  if (typeof tagName !== 'string') return fallback;
  const cleaned = tagName.trim().replace(/^v/i, '');
  if (!/^[0-9]+(?:\.[0-9]+){1,3}(?:-[0-9A-Za-z.-]+)?$/.test(cleaned)) {
    return fallback;
  }
  return `v${cleaned}`;
}

/**
 * Returns a safe current year (>= 2026) for evergreen footer notices.
 */
export function getEvergreenYear(now = new Date()) {
  const year = now instanceof Date && !Number.isNaN(now.getTime()) ? now.getFullYear() : 2026;
  return Math.max(2026, year);
}

/**
 * Long-press secondary characters matching Tapwing's QWERTZ/QWERTY key hints
 * (with German umlauts prioritized on a/o/u/s).
 */
export const LONG_PRESS_MAP = {
  a: 'ä',
  o: 'ö',
  u: 'ü',
  s: 'ß',
  q: '%',
  w: '\\',
  e: '|',
  r: '=',
  t: '[',
  z: ']',
  y: '*',
  i: '>',
  p: '}',
  d: '€',
  f: '_',
  g: '&',
  h: '-',
  j: '+',
  k: '(',
  l: ')',
  x: '"',
  c: "'",
  v: ':',
  b: ';',
  n: '!',
  m: '?',
};

/**
 * Resolves the long-press output character for a base key and shift state.
 */
export function getLongPressChar(key, isShift = false) {
  if (typeof key !== 'string' || key.length !== 1) return null;
  const mapped = LONG_PRESS_MAP[key.toLowerCase()];
  if (!mapped) return null;
  if (!isShift) return mapped;
  if (mapped === 'ß') return 'ẞ';
  return mapped.toUpperCase();
}

/**
 * Inserts text at the active cursor/selection range and returns the updated text & cursor position.
 */
export function insertAtCursor(text, selectionStart, selectionEnd, insertion) {
  const safeText = typeof text === 'string' ? text : '';
  const safeIns = typeof insertion === 'string' ? insertion : '';
  const len = safeText.length;
  const start = Number.isInteger(selectionStart)
    ? Math.min(len, Math.max(0, selectionStart))
    : len;
  const end = Number.isInteger(selectionEnd)
    ? Math.min(len, Math.max(start, selectionEnd))
    : start;
  const nextText = safeText.slice(0, start) + safeIns + safeText.slice(end);
  return {
    text: nextText,
    cursor: start + safeIns.length,
  };
}

/**
 * Deletes either the selected range or one character immediately before the cursor.
 */
export function deleteAtCursor(text, selectionStart, selectionEnd) {
  const safeText = typeof text === 'string' ? text : '';
  const len = safeText.length;
  const start = Number.isInteger(selectionStart)
    ? Math.min(len, Math.max(0, selectionStart))
    : len;
  const end = Number.isInteger(selectionEnd)
    ? Math.min(len, Math.max(start, selectionEnd))
    : start;

  if (end > start) {
    return {
      text: safeText.slice(0, start) + safeText.slice(end),
      cursor: start,
      changed: true,
    };
  }
  if (start === 0) {
    return { text: safeText, cursor: 0, changed: false };
  }
  return {
    text: safeText.slice(0, start - 1) + safeText.slice(start),
    cursor: start - 1,
    changed: true,
  };
}

/**
 * Selects QWERTY layout for English UI and QWERTZ for German UI.
 */
export function getKeyboardLayoutMode(lang) {
  return lang === 'en' ? 'qwerty' : 'qwertz';
}

