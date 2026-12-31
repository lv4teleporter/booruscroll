// Fills in the site's own login form with what was typed in the app, and sends it once. Asked again and again until it answers "sent".
// Checks for humans are left alone: the site runs them on its page, and the login waits until they are done. Other answers:
// "wait" (loading), "captcha" (its check isn't done), "terms" (someone has to read them), "none" (no login form here),
// "back" and "left" (it was sent from the page itself, and the form came back or is gone).
(function (name, pass) {
    if (window.danfeedSent) return 'wait'; // on its way
    if (document.readyState === 'loading' || !document.body) return 'wait';
    const flag = 'danfeed-login-sent';
    const seen = e => e.getClientRects().length && getComputedStyle(e).visibility !== 'hidden';
    const form = [...document.forms].find(f => f.querySelectorAll('input[type=password]').length === 1);
    let sent = null;
    try { sent = sessionStorage.getItem(flag); if (sent) sessionStorage.removeItem(flag); } catch (e) {}
    if (sent) return form ? 'back' : 'left';
    if ([...document.querySelectorAll('#tos-form, [role=dialog][aria-modal=true]')].some(seen)) return 'terms';
    if (!form) return document.readyState === 'complete' ? 'none' : 'wait';
    const secret = form.querySelector('input[type=password]');
    const user = [...form.querySelectorAll('input')].filter(i => /^(text|email)$/.test(i.type) && i.compareDocumentPosition(secret) & Node.DOCUMENT_POSITION_FOLLOWING).pop();
    if (!user) return 'none';
    const type = (field, text) => {
        if (field.value === text) return;
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(field, text);
        for (const kind of ['input', 'change']) field.dispatchEvent(new Event(kind, { bubbles: true }));
    };
    type(user, name); type(secret, pass);
    if (!form.danfeedWatched) { form.danfeedWatched = true; form.addEventListener('submit', () => { try { sessionStorage.setItem(flag, '1'); } catch (e) {} }); }
    if (form.querySelector('.cf-turnstile, .g-recaptcha, .h-captcha') &&
        ![...form.querySelectorAll('[name="cf-turnstile-response"], [name="g-recaptcha-response"], [name="h-captcha-response"]')].some(e => e.value)) return 'captcha';
    if (document.readyState !== 'complete' && !form.querySelector('[type=submit]')) return 'wait';
    const button = form.querySelector('input[type=submit], button[type=submit], button:not([type])');
    if (button && button.disabled) return 'captcha';
    window.danfeedSent = true;
    try { if (button) button.click(); else form.requestSubmit(); } finally { try { sessionStorage.removeItem(flag); } catch (e) {} } // the app knows
    return 'sent';
})
