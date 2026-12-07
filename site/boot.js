// Mark JS capability before first stylesheet paints; fail-safe ensures reveals never stay hidden.
document.documentElement.classList.add('js');
window.setTimeout(function () {
  if (!window.__melodriftBooted) {
    document.querySelectorAll('[data-reveal]').forEach(function (el) {
      el.classList.add('in', 'is-in');
    });
  }
}, 2500);
