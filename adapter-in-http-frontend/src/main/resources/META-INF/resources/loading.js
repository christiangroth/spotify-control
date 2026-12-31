// Loading feedback shared by all pages: a thin top bar for navigations and tracked requests,
// plus the boot state html[data-loading] that hides the page content (opacity only) until ready().
// Loaded synchronously in <head>, so the boot state is set before the first paint. Without JavaScript
// the attribute is never set and the content is visible right away.
// window.fetch is deliberately not wrapped: polling and SSE refreshes would make the bar flicker.
// Pages report their own user-triggered requests via spctlLoading.track(promise).
(function () {
  var SHOW_DELAY_MS = 150;
  var NAV_SAFETY_MS = 30000;
  var BOOT_SAFETY_MS = 8000;
  var LOADER_REMOVE_MS = 400;
  var root = document.documentElement;

  var pending = 0;
  var showTimer = null;
  var safetyTimer = null;
  var bootTimer = null;

  function bar() {
    return document.getElementById('app-nav-progress');
  }

  function setBarVisible(visible) {
    var el = bar();
    if (!el) return;
    el.classList.toggle('active', visible);
    el.setAttribute('aria-hidden', visible ? 'false' : 'true');
  }

  function clearTimers() {
    if (showTimer !== null) {
      clearTimeout(showTimer);
      showTimer = null;
    }
    if (safetyTimer !== null) {
      clearTimeout(safetyTimer);
      safetyTimer = null;
    }
  }

  function reset() {
    pending = 0;
    clearTimers();
    setBarVisible(false);
  }

  function start(safetyMs) {
    pending += 1;
    if (pending === 1) {
      showTimer = setTimeout(function () {
        showTimer = null;
        if (pending > 0) setBarVisible(true);
      }, SHOW_DELAY_MS);
    }
    if (safetyTimer !== null) clearTimeout(safetyTimer);
    safetyTimer = setTimeout(reset, safetyMs || NAV_SAFETY_MS);
  }

  function done() {
    if (pending === 0) return;
    pending -= 1;
    if (pending === 0) reset();
  }

  function track(promise) {
    start();
    return Promise.resolve(promise).then(function (value) {
      done();
      return value;
    }, function (error) {
      done();
      throw error;
    });
  }

  function ready() {
    if (bootTimer !== null) {
      clearTimeout(bootTimer);
      bootTimer = null;
    }
    if (!root.hasAttribute('data-loading')) return;
    root.removeAttribute('data-loading');
    root.setAttribute('data-loaded', '');
    setTimeout(function () {
      var loader = document.getElementById('app-loader');
      if (loader && loader.parentNode) loader.parentNode.removeChild(loader);
    }, LOADER_REMOVE_MS);
  }

  // Replays the fade-in on content that was just inserted into an element.
  function fresh(el) {
    if (!el) return;
    el.classList.remove('app-fresh');
    void el.offsetWidth;
    el.classList.add('app-fresh');
  }

  // Loads HTML into a container: the container is dimmed (aria-busy) while the request runs,
  // the bar shows for slow requests and the new content fades in.
  function loadInto(el, url, options) {
    el.setAttribute('aria-busy', 'true');
    return track(fetch(url, options).then(function (response) {
      if (!response.ok) throw new Error(response.status);
      return response.text();
    })).then(function (html) {
      el.innerHTML = html;
      fresh(el);
      return html;
    }).finally(function () {
      el.removeAttribute('aria-busy');
    });
  }

  // Navigation: same-origin links and form submits show the bar until the next page replaces this one.
  var navigating = false;

  function startNavigation() {
    if (navigating) return;
    navigating = true;
    start(NAV_SAFETY_MS);
  }

  function isSameOriginHttpUrl(rawUrl) {
    try {
      var url = new URL(rawUrl, window.location.href);
      if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
      if (url.origin !== window.location.origin) return null;
      return url;
    } catch (e) {
      return null;
    }
  }

  function isNonSelfTarget(target) {
    return target && target.toLowerCase() !== '_self';
  }

  // Registered in the bubble phase of window, so handlers on the document can still cancel the navigation.
  window.addEventListener('click', function (event) {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    var link = event.target && event.target.closest ? event.target.closest('a[href]') : null;
    if (!link) return;
    if (link.hasAttribute('download') || link.hasAttribute('data-bs-toggle')) return;
    if (isNonSelfTarget(link.getAttribute('target'))) return;
    var url = isSameOriginHttpUrl(link.getAttribute('href'));
    if (!url) return;
    if (url.pathname === window.location.pathname && url.search === window.location.search && url.hash !== '') return;
    startNavigation();
  });

  window.addEventListener('submit', function (event) {
    if (event.defaultPrevented) return;
    var form = event.target;
    if (!form || form.tagName !== 'FORM') return;
    var submitter = event.submitter;
    var target = (submitter && submitter.getAttribute('formtarget')) || form.getAttribute('target');
    if (isNonSelfTarget(target)) return;
    var action = (submitter && submitter.getAttribute('formaction')) || form.getAttribute('action') || window.location.href;
    if (!isSameOriginHttpUrl(action)) return;
    startNavigation();
  });

  window.addEventListener('beforeunload', startNavigation);

  // Back/forward cache: the restored page must not keep a running bar or a hidden boot state.
  window.addEventListener('pageshow', function (event) {
    if (event.persisted) {
      navigating = false;
      reset();
      ready();
    }
  });
  window.addEventListener('hashchange', function () {
    navigating = false;
    reset();
  });

  // Boot state: pages are rendered on the server, so the content is complete once the document is parsed.
  // A page that renders its content on the client sets data-boot on <html> and calls ready() itself.
  root.setAttribute('data-loading', '');
  bootTimer = setTimeout(ready, BOOT_SAFETY_MS);
  if (!root.hasAttribute('data-boot')) {
    document.addEventListener('DOMContentLoaded', ready);
  }

  window.spctlLoading = { start: start, done: done, track: track, ready: ready, fresh: fresh, loadInto: loadInto };
})();
