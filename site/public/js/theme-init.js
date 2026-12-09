(function () {
  try {
    var saved = localStorage.getItem('tapwing-site-color-mode');
    var prefersDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    var mode = (saved === 'dark' || saved === 'light') ? saved : (prefersDark ? 'dark' : 'light');
    document.documentElement.dataset.colorMode = mode;
  } catch (e) {
    // Ignore storage access restrictions
  }
})();
