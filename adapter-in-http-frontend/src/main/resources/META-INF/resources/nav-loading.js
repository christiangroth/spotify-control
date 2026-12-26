(function () {
    var SHOW_DELAY_MS = 150;
    var SAFETY_HIDE_MS = 30000;
    var progressBar = document.getElementById('app-nav-progress');
    if (!progressBar) return;

    var showTimer = null;
    var safetyTimer = null;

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

    function show() {
        progressBar.classList.add('active');
        progressBar.setAttribute('aria-hidden', 'false');
        safetyTimer = setTimeout(hide, SAFETY_HIDE_MS);
    }

    function hide() {
        clearTimers();
        progressBar.classList.remove('active');
        progressBar.setAttribute('aria-hidden', 'true');
    }

    function scheduleShow(event) {
        if (event.defaultPrevented) return;
        clearTimers();
        showTimer = setTimeout(function () {
            showTimer = null;
            // Re-check after dispatch so handlers registered later on document can cancel navigation.
            if (event.defaultPrevented) return;
            show();
        }, SHOW_DELAY_MS);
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

    document.addEventListener('click', function (event) {
        if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
            return;
        }
        var link = event.target && event.target.closest ? event.target.closest('a[href]') : null;
        if (!link) return;
        if (link.hasAttribute('download') || link.hasAttribute('data-bs-toggle')) return;
        if (isNonSelfTarget(link.getAttribute('target'))) return;

        var url = isSameOriginHttpUrl(link.getAttribute('href'));
        if (!url) return;
        if (url.pathname === window.location.pathname && url.search === window.location.search && url.hash !== '') {
            return;
        }
        scheduleShow(event);
    });

    document.addEventListener('submit', function (event) {
        if (event.defaultPrevented) return;
        var form = event.target;
        if (!form || form.tagName !== 'FORM') return;
        var submitter = event.submitter;
        var target = (submitter && submitter.getAttribute('formtarget')) || form.getAttribute('target');
        if (isNonSelfTarget(target)) return;

        var action = (submitter && submitter.getAttribute('formaction')) || form.getAttribute('action') || window.location.href;
        if (!isSameOriginHttpUrl(action)) return;
        scheduleShow(event);
    });

    window.addEventListener('pageshow', hide);
    window.addEventListener('hashchange', hide);
})();
