// Run the production snippets against in-memory DOM doubles (not Android WebView).
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const { runInNewContext } = require('node:vm');
const assert = require('node:assert/strict');
const { test } = require('node:test');

const source = readFileSync(resolve(__dirname,
    '../../../android/src/android/app/src/main/java/com/openminis/app/browser/BrowserUseJS.kt'), 'utf8');
const readable = source.match(/fun getReadable\(\): String = """([\s\S]+?)"""\.trimIndent\(\)/)[1];
const text = source.slice(source.indexOf('fun getText('), source.indexOf('// -- Get Readable --'));
const [selectedText, bodyText] = [...text.matchAll(/"""([\s\S]+?)"""\.trimIndent\(\)/g)].map(match => match[1]);

function run(js, { body = '', article, title = 'Specification' } = {}) {
    const document = {
        body: { innerText: body }, title,
        querySelector: selector => selector === 'article' && article !== undefined ? { innerText: article } : null,
    };
    return JSON.parse(runInNewContext(js, {
        document, location: { href: 'https://example.test/solar' },
        window: { getComputedStyle: () => ({ display: 'block' }) },
    }, { timeout: 1000 }));
}

test('get_readable extracts the article rather than just its title', () => {
    const result = run(readable, { body: 'menu', article: 'Placa Solar:\n 200 W' });
    assert.equal(result.source, 'article');
    assert.equal(result.text, 'Placa Solar: 200 W');
    assert.equal(result.length, result.text.length);
});

test('a title with no body text does not supply evidence', () => {
    const result = run(readable, { body: ' \n ', title: '200 W' });
    assert.equal(result.length, 0);
    assert.equal(result.text, '');
});

test('get_text returns body/selected text, missing selector is a distinct error', () => {
    assert.equal(run(bodyText, { body: 'Placa Solar: 200 W' }).url, 'https://example.test/solar');
    const selected = selectedText.replaceAll('$sel', 'article');
    assert.equal(run(selected, { article: '200 W' }).text, '200 W');
    assert.match(run(selected).error, /Element not found/);
});

test('DOM extraction stays within the existing caps', () => {
    assert.equal(run(bodyText, { body: 'x'.repeat(20000) }).text.length, 10000);
    assert.equal(run(readable, { body: 'y'.repeat(20000) }).text.length, 15000);
});
