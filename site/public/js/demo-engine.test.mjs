import test from 'node:test';
import assert from 'node:assert/strict';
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

test('evaluateInlineMath computes inline expressions ending with =', () => {
  const mul = evaluateInlineMath('24*7=');
  assert.equal(mul?.result, '168');
  assert.equal(mul?.completedText, '24*7=168');

  const precedence = evaluateInlineMath('Preis: 12+3*4=');
  assert.equal(precedence?.result, '24');
  assert.equal(precedence?.completedText, 'Preis: 12+3*4=24');

  const divByZero = evaluateInlineMath('10/0=');
  assert.equal(divByZero, null);

  const nonMath = evaluateInlineMath('Hallo Tapwing');
  assert.equal(nonMath, null);
});

test('expandTextShortcut expands German and English date/time tokens', () => {
  const fixedDate = new Date(2026, 11, 8, 14, 5); // 08.12.2026 14:05
  const deDate = expandTextShortcut('Heute ist /datum', fixedDate);
  assert.equal(deDate.expanded, true);
  assert.equal(deDate.text, 'Heute ist 08.12.2026');

  const deTime = expandTextShortcut('Termin /zeit', fixedDate);
  assert.equal(deTime.expanded, true);
  assert.equal(deTime.text, 'Termin 14:05 Uhr');

  const unchanged = expandTextShortcut('Normaler Satz', fixedDate);
  assert.equal(unchanged.expanded, false);
  assert.equal(unchanged.text, 'Normaler Satz');
});

test('getSuggestions and applySuggestion support Bavarian, German, and next-word predictions', () => {
  const prefix = getSuggestions('Tap', 'de');
  assert.equal(prefix[0], 'Tapwing');
  assert.equal(prefix.length, 3);

  const next = getSuggestions('Servus ', 'de');
  assert.deepEqual(next, ['miteinander', 'wie', 'dahoam']);

  const replaced = applySuggestion('Hallo Tap', 'Tapwing');
  assert.equal(replaced, 'Hallo Tapwing ');

  const appended = applySuggestion('Hallo ', 'Welt');
  assert.equal(appended, 'Hallo Welt ');
});

test('resolveDictationResult switches cleanly between 3 modes and voice edits', () => {
  const verbatim = resolveDictationResult({ lang: 'de', scenarioIndex: 0, mode: 'verbatim' });
  assert.match(verbatim.text, /Ähm servus Anna/);

  const natural = resolveDictationResult({ lang: 'de', scenarioIndex: 0, mode: 'natural' });
  assert.doesNotMatch(natural.text, /Ähm/);
  assert.match(natural.text, /Freitag um 15:00 Uhr/);

  const pro = resolveDictationResult({
    lang: 'de',
    scenarioIndex: 0,
    mode: 'natural',
    voiceEdit: 'professional',
  });
  assert.match(pro.text, /Guten Tag Anna/);
  assert.equal(pro.activeEdit, 'professional');
});

test('clampKeyboardHeight enforces Tapwing 75%-135% range', () => {
  assert.equal(clampKeyboardHeight(50), 75);
  assert.equal(clampKeyboardHeight(105.4), 105);
  assert.equal(clampKeyboardHeight(200), 135);
  assert.equal(clampKeyboardHeight('invalid'), 100);
});

test('computeChecklistProgress tracks 3 closed-test steps accurately', () => {
  assert.deepEqual(computeChecklistProgress([]), {
    completedCount: 0,
    totalCount: 3,
    percent: 0,
    isComplete: false,
  });

  assert.deepEqual(computeChecklistProgress(['step-group', 'step-optin', 'bogus']), {
    completedCount: 2,
    totalCount: 3,
    percent: 67,
    isComplete: false,
  });

  assert.equal(
    computeChecklistProgress(['step-group', 'step-optin', 'step-install']).isComplete,
    true
  );
});

test('formatReleaseTag sanitizes GitHub release tags with evergreen fallback', () => {
  assert.equal(formatReleaseTag('v3.0.0'), 'v3.0.0');
  assert.equal(formatReleaseTag('2.9.6'), 'v2.9.6');
  assert.equal(formatReleaseTag('v4.1.0-beta.2'), 'v4.1.0-beta.2');
  assert.equal(formatReleaseTag('not-a-tag', 'Aktuelles Release'), 'Aktuelles Release');
  assert.equal(formatReleaseTag(null, 'Latest Release'), 'Latest Release');
});

test('getEvergreenYear returns current year >= 2026', () => {
  assert.equal(getEvergreenYear(new Date(2028, 5, 1)), 2028);
  assert.equal(getEvergreenYear(new Date(2020, 0, 1)), 2026);
});

test('getLongPressChar maps German umlauts and secondary symbols with shift support', () => {
  assert.equal(getLongPressChar('a', false), 'ä');
  assert.equal(getLongPressChar('o', false), 'ö');
  assert.equal(getLongPressChar('u', false), 'ü');
  assert.equal(getLongPressChar('s', false), 'ß');
  assert.equal(getLongPressChar('a', true), 'Ä');
  assert.equal(getLongPressChar('s', true), 'ẞ');
  assert.equal(getLongPressChar('d', false), '€');
  assert.equal(getLongPressChar('SPACE', false), null);
});

test('insertAtCursor and deleteAtCursor edit mid-text and selections accurately', () => {
  const inserted = insertAtCursor('Hallo Welt', 5, 5, ' Tapwing');
  assert.deepEqual(inserted, { text: 'Hallo Tapwing Welt', cursor: 13 });

  const replaced = insertAtCursor('Hallo Welt', 6, 10, 'Android');
  assert.deepEqual(replaced, { text: 'Hallo Android', cursor: 13 });

  const deletedOne = deleteAtCursor('Hallo Welt', 5, 5);
  assert.deepEqual(deletedOne, { text: 'Hall Welt', cursor: 4, changed: true });

  const deletedRange = deleteAtCursor('Hallo Welt', 0, 6);
  assert.deepEqual(deletedRange, { text: 'Welt', cursor: 0, changed: true });

  const noop = deleteAtCursor('Hallo', 0, 0);
  assert.deepEqual(noop, { text: 'Hallo', cursor: 0, changed: false });
});

test('getKeyboardLayoutMode selects QWERTY for English and QWERTZ for German', () => {
  assert.equal(getKeyboardLayoutMode('en'), 'qwerty');
  assert.equal(getKeyboardLayoutMode('de'), 'qwertz');
  assert.equal(getKeyboardLayoutMode(), 'qwertz');
});
