// Light or dark, as chosen on this device, before the first paint (index.html).
try {
  var t = localStorage.getItem('theme');
  if (t === 'light' || t === 'dark') document.documentElement.style.colorScheme = t;
} catch (e) {}
