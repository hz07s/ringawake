// Before the first paint, so that a chosen theme does not flash. The keys are those of src/prefs.ts.
try {
  const { theme, accent } = JSON.parse(localStorage.getItem('prefs') || '{}');
  if (theme === 'light' || theme === 'dark') document.documentElement.dataset.theme = theme;
  if (accent) document.documentElement.dataset.accent = accent;
} catch {}
