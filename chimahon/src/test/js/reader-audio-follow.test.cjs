const assert = require('node:assert/strict');
const test = require('node:test');

global.window = global;
require('../../main/assets/novel/reader.js');

test('forward narration requests the next chapter when its opening line also occurred earlier', () => {
    const reader = window.hoshiReader;
    const text = 'HiThereEnd';
    const node = { data: text };
    reader.audioIndex = { text, offsets: Array.from(text, (_, index) => [node, index]) };
    reader.audioCursor = { start: 7, end: 9, index: 2 };
    global.document = { createRange: () => ({ setStart() {}, setEnd() {} }) };
    reader.audioRangeVisible = () => true;

    assert.equal(reader.followCue('Hi', 3, 'End', '', 'ADVANCE'), 'chapter');
    assert.equal(reader.audioCursor, null);
});
