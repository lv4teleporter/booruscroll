// Leaves only the site's own login or sign-up form on its page, in the app's colors. The form itself isn't touched:
// it still sends what is typed straight to the site. Answers "form", "wait" (still loading) or "none" (show the page as it is).
(function (signUp, again, site, back, field, line, ink, dim, accent) {
    if (document.getElementById('danfeed-style')) return 'form';
    // Terms someone has to accept first stay as the site shows them. That is theirs to read and answer.
    if ([...document.querySelectorAll('#tos-form, [role=dialog][aria-modal=true]')].some(e => e.getClientRects().length && getComputedStyle(e).visibility !== 'hidden')) return 'none';
    const forms = [...document.forms].filter(f => f.querySelector('input[type=password]'));
    const count = f => f.querySelectorAll('input:not([type=hidden])').length;
    const passwords = f => f.querySelectorAll('input[type=password]').length;
    const form = signUp ? forms.sort((a, b) => count(b) - count(a))[0] : forms.find(f => passwords(f) === 1);
    const loading = document.readyState === 'loading';
    if (loading) return 'wait';
    if (!form || signUp && count(form) < 3 && passwords(form) < 2) return document.readyState === 'complete' ? 'none' : 'wait'; // on a sign-up page, a small form is the login box
    // Keep what someone has to read: problems with what they typed, rules, captchas.
    const matters = e => e.querySelector('iframe[src*="captcha"], iframe[src*="challenges.cloudflare"], .g-recaptcha, .h-captcha, .cf-turnstile') ||
        !e.querySelector('form, nav, iframe') && e.innerText && e.innerText.trim().length < (signUp && (e.parentElement === form.parentElement || form.contains(e)) ? 2000 : 500) && !/^(NAV|HEADER|FOOTER|SCRIPT|STYLE)$/.test(e.tagName) &&
        !/foot|menu|nav/i.test(e.id + ' ' + e.className) &&
        (again && !signUp && e.parentElement !== document.body || // the form came back, so whatever is written around it may say why
            /error|incorrect|invalid|wrong|failed|denied|banned|too many|captcha/i.test(e.innerText) || signUp && /already|taken|required|must|agree|rules|terms|years/i.test(e.innerText));
    for (let e = form; e !== document.body && e.parentElement; e = e.parentElement) {
        e.classList.add('danfeed-keep');
        for (const other of e.parentElement.children) if (other !== e && !/^(SCRIPT|STYLE|LINK)$/.test(other.tagName)) other.classList.add(matters(other) ? 'danfeed-note' : 'danfeed-gone');
        for (const text of [...e.parentElement.childNodes]) if (text.nodeType === 3 && text.data.trim()) { // loose words
            const note = document.createElement('span'); text.replaceWith(note); note.append(text); note.classList.add(matters(note) ? 'danfeed-note' : 'danfeed-gone');
        }
    }
    // A login was sent and the form is back. Some sites (Gelbooru) don't say a word about it, so the app does.
    const sent = 'danfeed-login-sent', store = { get: () => { try { return sessionStorage.getItem(sent); } catch (e) { return null; } }, set: v => { try { v ? sessionStorage.setItem(sent, v) : sessionStorage.removeItem(sent); } catch (e) {} } };
    const refused = !signUp && store.get();
    store.set(null);
    if (!signUp) form.addEventListener('submit', () => store.set('1'));
    if (refused && ![...document.querySelectorAll('.danfeed-note')].some(e => /error|incorrect|invalid|wrong|failed|denied|banned|too many|captcha/i.test(e.innerText))) {
        const note = document.createElement('div');
        note.className = 'danfeed-note'; note.setAttribute('role', 'alert');
        note.textContent = `${site} didn’t accept that login. Check your username and password.`;
        form.before(note);
    }
    let view = document.querySelector('meta[name=viewport]');
    if (!view) { view = document.createElement('meta'); view.name = 'viewport'; document.head.append(view); }
    view.content = 'width=device-width, initial-scale=1';
    const style = document.createElement('style');
    style.id = 'danfeed-style';
    style.textContent = `
        .danfeed-gone { display: none !important }
        html, body, .danfeed-keep { background: ${back} !important; color: ${ink} !important; border: 0 !important; box-shadow: none !important; float: none !important; position: static !important;
            width: auto !important; min-width: 0 !important; max-width: none !important; height: auto !important; margin: 0 !important; padding: 0 !important; display: block !important; text-align: left !important }
        body { padding: 24px 22px !important; font: 16px/1.45 sans-serif !important }
        .danfeed-note { display: block !important; background: ${field} !important; color: ${ink} !important; border: 0 !important; border-radius: 14px !important; padding: 12px 14px !important; margin: 0 0 18px !important;
            width: auto !important; height: auto !important; float: none !important; position: static !important; font: 15px/1.45 sans-serif !important; text-align: left !important }
        .danfeed-note *, form.danfeed-keep * { color: inherit !important; font-family: sans-serif !important }
        form.danfeed-keep table, form.danfeed-keep tbody, form.danfeed-keep tr, form.danfeed-keep td, form.danfeed-keep th { display: block !important; width: auto !important; background: none !important; border: 0 !important; padding: 0 !important; text-align: left !important }
        form.danfeed-keep a, .danfeed-note a { color: ${accent} !important }
        form.danfeed-keep br { display: none !important }
        form.danfeed-keep label { color: ${dim} !important }
        form.danfeed-keep img { max-width: 100% !important }
        form.danfeed-keep input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=image]), form.danfeed-keep select, form.danfeed-keep textarea, form.danfeed-keep button {
            display: block !important; box-sizing: border-box !important; width: 100% !important; min-height: 50px !important; margin: 6px 0 18px !important; padding: 12px 16px !important;
            background: ${field} !important; color: ${ink} !important; border: 1px solid ${line} !important; border-radius: 14px !important; font: 16px sans-serif !important; box-shadow: none !important }
        form.danfeed-keep input[type=submit]:not(#a):not(#b), form.danfeed-keep button:not(#a):not(#b) { background: ${ink} !important; color: ${back} !important; border-radius: 25px !important; font-weight: 600 !important; margin-top: 8px !important }
        form.danfeed-keep input[type=checkbox], form.danfeed-keep input[type=radio] { width: 22px !important; height: 22px !important; margin: 6px 10px 18px 0 !important; vertical-align: middle !important; accent-color: ${accent} }
        form.danfeed-keep [hidden], form.danfeed-keep input[type=hidden] { display: none !important }`;
    document.head.append(style);
    scrollTo(0, 0);
    return 'form';
})
