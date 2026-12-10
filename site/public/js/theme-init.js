(function () {
  try {
    var saved = localStorage.getItem('tapwing-site-color-mode');
    var prefersDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    var mode = (saved === 'dark' || saved === 'light') ? saved : (prefersDark ? 'dark' : 'light');
    document.documentElement.dataset.colorMode = mode;
    // Sync the tab icon with the active mode before the favicon is fetched.
    var icons = document.querySelectorAll('link[data-favicon]');
    for (var i = 0; i < icons.length; i++) {
      icons[i].media = icons[i].dataset.favicon === mode ? 'all' : 'not all';
    }
  } catch (e) {
    // Ignore storage access restrictions
  }
})();
