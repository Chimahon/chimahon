const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const script = new vm.Script(fs.readFileSync(path.join(__dirname, '../../main/assets/novel/reader.js'), 'utf8'));

function pagedReader(writingMode) {
    const body = { scrollLeft: 0, scrollTop: 0, scrollWidth: 250, scrollHeight: 250 };
    const window = {
        document: { body, documentElement: { scrollTop: 0, scrollLeft: 0 } },
        getComputedStyle: () => ({ writingMode }),
        innerWidth: 100, innerHeight: 100, scrollX: 0, scrollY: 0,
    };
    window.window = window;
    script.runInNewContext(window);
    return window.hoshiReader;
}

for (const writingMode of ['horizontal-tb', 'vertical-rl']) {
    test(`chapter limits and partial last page in ${writingMode}`, () => {
        const reader = pagedReader(writingMode);
        const context = reader.getScrollContext();
        const axis = writingMode === 'vertical-rl' ? 'scrollTop' : 'scrollLeft';
        for (const [direction, result, offset] of [
            ['back', 'limit', 0],
            ['forward', 'scrolled', 100],
            ['forward', 'scrolled', 150],
            ['forward', 'limit', 150],
            ['back', 'scrolled', 100],
            ['back', 'scrolled', 0],
            ['back', 'limit', 0],
        ]) {
            assert.equal(reader.paginate(direction), result);
            assert.equal(context.scrollEl[axis], offset);
        }
    });

    test(`native selection holds its page and releases it in ${writingMode}`, () => {
        const reader = pagedReader(writingMode);
        const context = reader.getScrollContext();
        const axis = writingMode === 'vertical-rl' ? 'scrollTop' : 'scrollLeft';
        reader.paginate('forward');
        reader.setNativeSelectionActive(true);
        context.scrollEl[axis] += 20;
        reader.handlePagedBodyScroll();
        assert.equal(context.scrollEl[axis], 100);
        reader.setNativeSelectionActive(false);
        assert.equal(reader.paginate('forward'), 'scrolled');
        assert.equal(context.scrollEl[axis], 150);
    });
}
