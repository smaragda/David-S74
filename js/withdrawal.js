(() => {
    const form = document.getElementById('withdrawal');
    const result = document.getElementById('result');
    const button = form.querySelector('button');
    let id;
    form.hidden = false;
    form.addEventListener('input', () => { id = null; });
    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (button.disabled) return;
        const payload = Object.fromEntries(new FormData(form));
        for (const field of form.querySelectorAll('input')) field.readOnly = true;
        button.disabled = true;
        result.textContent = 'Odesíláme…';
        try {
            id = id || crypto.randomUUID();
            const response = await fetch(window.S74_VOUCHER_API + '/api/public/withdrawals', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ id, ...payload }),
                signal: AbortSignal.timeout(20000)
            });
            if (response.status === 202) {
                form.hidden = true;
                form.reset();
                result.textContent = 'Odstoupení jsme přijali. Potvrzení vám zašleme e-mailem. O vyřízení vás budeme informovat zvlášť.';
            } else if (response.status === 400 || response.status === 429) {
                result.textContent = (await response.json()).message;
            } else throw Error();
        } catch {
            result.textContent = 'Přijetí se nepodařilo ověřit. Zkuste odeslání znovu nebo využijte e-mail níže.';
        } finally {
            for (const field of form.querySelectorAll('input')) field.readOnly = false;
            button.disabled = false;
            result.focus();
        }
    });
})();
