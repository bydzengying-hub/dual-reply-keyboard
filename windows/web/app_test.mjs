import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const htmlPath = path.join(__dirname, "app.html");
const html = fs.readFileSync(htmlPath, "utf8");

function extractInlineScript(doc) {
  const scripts = [...doc.matchAll(/<script(\s+[^>]*)?>([\s\S]*?)<\/script>/gi)];
  assert.equal(scripts.length, 1, "app.html should contain exactly one <script> block");
  assert.ok(!/src\s*=/i.test(scripts[0][1] || ""), "inline script must not have src attribute");
  return scripts[0][2];
}

function loadCore() {
  const code = extractInlineScript(html);
  let exported = null;
  const sandbox = {
    globalThis: {
      __DUALREPLY_EXPORT__: (obj) => {
        exported = obj;
      }
    },
    console
  };
  vm.createContext(sandbox);
  vm.runInContext(code, sandbox, { filename: "app.html" });
  assert.ok(exported, "expected __DUALREPLY_EXPORT__ to be called");
  return exported;
}

const core = loadCore();

test("app.html is 100% offline-safe and has valid DOM IDs", () => {
  assert.match(html, /<title>双版回信 Windows<\/title>/);
  assert.ok(!/<script[^>]+src\s*=/i.test(html), "must not reference external scripts");
  assert.ok(!/<link[^>]+href\s*=\s*["']https?:/i.test(html), "must not reference external stylesheets or fonts");

  const code = extractInlineScript(html);
  const declaredIds = new Set([...html.matchAll(/\bid="([^"]+)"/g)].map((m) => m[1]));
  const helperRefs = [...code.matchAll(/\$\("([^"]+)"\)/g)].map((m) => m[1]);
  const directRefs = [...code.matchAll(/document\.getElementById\("([^"]+)"\)/g)].map((m) => m[1]);
  const allRefs = [...new Set([...helperRefs, ...directRefs])];
  assert.ok(allRefs.length >= 25, "expected at least 25 DOM ID references");
  const missing = allRefs.filter((id) => !declaredIds.has(id));
  assert.deepEqual(missing, [], `Missing DOM IDs: ${missing.join(", ")}`);
});

test("chatURL handles OpenAI and Anthropic variants", () => {
  assert.equal(core.chatURL("https://api.openai.com/v1", "openai"), "https://api.openai.com/v1/chat/completions");
  assert.equal(core.chatURL("https://api.deepseek.com/", "openai"), "https://api.deepseek.com/chat/completions");
  assert.equal(
    core.chatURL("https://generativelanguage.googleapis.com/v1beta/openai", "openai"),
    "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
  );
  assert.equal(core.chatURL("https://api.openai.com/v1/chat/completions", "openai"), "https://api.openai.com/v1/chat/completions");

  assert.equal(core.chatURL("https://api.anthropic.com", "anthropic"), "https://api.anthropic.com/v1/messages");
  assert.equal(core.chatURL("https://api.anthropic.com/v1", "anthropic"), "https://api.anthropic.com/v1/messages");
  assert.equal(core.chatURL("https://api.anthropic.com/v1/messages", "anthropic"), "https://api.anthropic.com/v1/messages");
});

function plain(obj) {
  return JSON.parse(JSON.stringify(obj));
}

test("resolveExtraParams follows Gemini fastMode rules and honors overrides", () => {
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-2.5-flash", extraJSON: "" },
      true
    )),
    { reasoning_effort: "none" }
  );
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-2.5-pro", extraJSON: "" },
      true
    )),
    {}
  );
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-3.5-flash", extraJSON: "" },
      true
    )),
    { reasoning_effort: "low" }
  );
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-3.5-flash-lite", extraJSON: "" },
      true
    )),
    {}
  );
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-2.5-flash", extraJSON: '{"reasoning_effort":"high"}' },
      true
    )),
    { reasoning_effort: "high" }
  );
  assert.deepStrictEqual(
    plain(core.resolveExtraParams(
      { kind: "openai", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: "gemini-2.5-flash", extraJSON: "" },
      false
    )),
    {}
  );
});

test("StreamDraftParser handles incremental chunks, partial marker guard, fences, and JSON fallback", () => {
  const s1 = core.StreamDraftParser.parse("===BR", false);
  assert.equal(s1.brief, "");
  assert.equal(s1.briefDone, false);

  const s2 = core.StreamDraftParser.parse("===BRIEF===\nPersze, holnap jó.\n===FU", false);
  assert.equal(s2.brief, "Persze, holnap jó.");
  assert.equal(s2.comprehensive, "");
  assert.equal(s2.briefDone, false);

  const s3 = core.StreamDraftParser.parse(
    "```text\n===BRIEF===\nPersze, holnap jó.\n===FULL===\nSzia! Nekem jó a holnap délután, találkozzunk háromkor.\n```",
    true
  );
  assert.equal(s3.brief, "Persze, holnap jó.");
  assert.equal(s3.comprehensive, "Szia! Nekem jó a holnap délután, találkozzunk háromkor.");
  assert.equal(s3.briefDone, true);
  assert.equal(s3.comprehensiveDone, true);

  const sJson = core.StreamDraftParser.parse('{"brief":"Ok!","comprehensive":"Sounds good to me."}', true);
  assert.equal(sJson.brief, "Ok!");
  assert.equal(sJson.comprehensive, "Sounds good to me.");
});

test("DualReplyParser handles JSON, alternative keys, deduplication, sections, quotes, and errors", () => {
  const clean = core.DualReplyParser.parseDualDraft('{"brief":"好的没问题！","comprehensive":"收到，明天下午三点准时碰面，文件我也会提前发群里。"}');
  assert.equal(clean.brief, "好的没问题！");
  assert.match(clean.comprehensive, /明天下午三点/);

  const hu = core.DualReplyParser.parseDualDraft(
    '{"incoming_zh":"问明天是否方便","brief":"\\"Holnap jó nekem.\\"","brief_zh":"明天我可以。","comprehensive":"Szia, holnap délután 3 órakor ráérek.","comprehensive_zh":"你好，明天下午三点我有空。"}'
  );
  assert.equal(hu.brief, "Holnap jó nekem.");
  assert.equal(hu.briefZh, "明天我可以。");
  assert.equal(hu.incomingZh, "问明天是否方便");

  const dup = core.DualReplyParser.parseDualDraft(
    '{"brief":"明天见！","brief_zh":"明天见！","comprehensive":"明天上午十点办公室见。","comprehensive_zh":"明天上午十点办公室见。"}'
  );
  assert.equal(dup.briefZh, "");
  assert.equal(dup.comprehensiveZh, "");

  const alt = core.DualReplyParser.parseDualDraft('{"short":"Sure!","detailed":"Yes, let us meet tomorrow at 2 PM."}');
  assert.equal(alt.brief, "Sure!");
  assert.equal(alt.comprehensive, "Yes, let us meet tomorrow at 2 PM.");

  const sec = core.DualReplyParser.parseDualDraft("简略版：周四可以。\n\n全面版：您好，周四下午两点方便，我提前把资料发您。");
  assert.equal(sec.brief, "周四可以。");
  assert.match(sec.comprehensive, /周四下午两点/);

  assert.throws(() => core.DualReplyParser.parseDualDraft("   "));
  assert.throws(() => core.DualReplyParser.parseDualDraft('{"brief":"Only one"}'));
});

test("DualReplyParser refined & single text helpers strip wrappers", () => {
  const r1 = core.DualReplyParser.parseRefinedDraft('{"text":"Could we push this to Friday?","zh":"能推迟到周五吗？"}');
  assert.equal(r1.text, "Could we push this to Friday?");
  assert.equal(r1.zhPreview, "能推迟到周五吗？");

  const r2 = core.DualReplyParser.parseRefinedDraft('修改后：「周五下午三点再联系吧。」');
  assert.equal(r2.text, "周五下午三点再联系吧。");
  assert.equal(r2.zhPreview, "");
});

test("extractStreamDelta & extractText handle OpenAI, Anthropic, and thinking exhaustion", () => {
  assert.deepStrictEqual(
    plain(core.extractStreamDelta({ choices: [{ delta: { content: "Szia" } }] }, "openai")),
    { delta: "Szia", hasReasoning: false }
  );
  assert.deepStrictEqual(
    plain(core.extractStreamDelta({ choices: [{ delta: { reasoning_content: "thinking..." } }] }, "openai")),
    { delta: "", hasReasoning: true }
  );
  assert.deepStrictEqual(
    plain(core.extractStreamDelta({ type: "content_block_delta", delta: { type: "text_delta", text: "Hello" } }, "anthropic")),
    { delta: "Hello", hasReasoning: false }
  );

  assert.equal(
    core.extractText({ choices: [{ message: { content: "Rendben!" } }] }, "openai", "gpt-4o-mini"),
    "Rendben!"
  );
  assert.equal(
    core.extractText({ content: [{ type: "text", text: "Hello " }, { type: "text", text: "world" }] }, "anthropic", "claude"),
    "Hello world"
  );
  assert.throws(
    () => core.extractText({ choices: [{ message: { content: "", reasoning_content: "exhausted" } }] }, "openai", "gemini-2.5-pro"),
    /思考型模型/
  );
});

test("Prompt builders include auto-language rule and deduplicate identical draft hint", () => {
  const pPolishSame = core.buildStreamPolishPrompt(
    "周四没空，改周五下午3点",
    core.STYLES.natural,
    core.LANGUAGES.auto,
    core.DEFAULT_CONFIG,
    "周四没空，改周五下午3点"
  );
  assert.match(pPolishSame, /默认使用与草稿相同的语言/);
  assert.ok(!pPolishSame.includes("额外修改要求"), "should not duplicate identical draft as hint");

  const pPolishDiff = core.buildStreamPolishPrompt(
    "周四没空，改周五下午3点",
    core.STYLES.formal,
    core.LANGUAGES.hu,
    core.DEFAULT_CONFIG,
    "客气点写"
  );
  assert.match(pPolishDiff, /额外修改要求：「客气点写」/);
  assert.match(pPolishDiff, /Hungarian/);

  const pDual = core.buildStreamDualReplyPrompt(
    "Szia!",
    "明天再聊",
    core.STYLES.natural,
    core.INTENTS.defer,
    core.LANGUAGES.auto,
    core.DEFAULT_CONFIG
  );
  assert.match(pDual, /我的要点：「明天再聊」/);
  assert.match(pDual, /===BRIEF===/);
  assert.match(pDual, /===FULL===/);
});

test("normalizeConfig keeps compatibility with Android JevConfig JSON and Windows options", () => {
  const c = core.normalizeConfig({
    genKind: "anthropic",
    genBase: "https://api.anthropic.com",
    genKey: "sk-ant-1234",
    genModel: "claude-3-5-haiku-latest",
    defaultStyle: "warm",
    defaultLanguage: "hu",
    fastMode: false,
    showChinesePreview: true,
    directInsertMode: true,
    hideAfterInsert: true,
    hotkey: "Ctrl + Alt + Spacebar",
    shortcutGrabDraft: "ctrl+shift+g",
    shortcutBrief: "F7",
    shortcutFull: "none"
  });
  assert.equal(c.genKind, "anthropic");
  assert.equal(c.defaultStyle, "warm");
  assert.equal(c.defaultLanguage, "hu");
  assert.equal(c.fastMode, false);
  assert.equal(c.showChinesePreview, true);
  assert.equal(c.directInsertMode, true);
  assert.equal(c.hideAfterInsert, true);
  assert.equal(c.hotkey, "ctrl+alt+space");
  assert.equal(c.shortcutGrabDraft, "ctrl+shift+g");
  assert.equal(c.shortcutBrief, "f7");
  assert.equal(c.shortcutFull, "none");
  assert.equal(c.alwaysOnTop, true);

  const def = core.normalizeConfig({});
  assert.equal(def.directInsertMode, false);
  assert.equal(def.hideAfterInsert, false);
  assert.equal(def.hotkey, "alt+q");
  assert.equal(def.shortcutGrabDraft, "alt+g");
  assert.equal(def.shortcutBrief, "alt+1");
  assert.equal(def.shortcutFull, "alt+2");
});

test("hotkey normalization, formatting, event recording, and matching work accurately", () => {
  assert.equal(core.normalizeHotkeySpec("Shift + Control + Spacebar", "alt+q"), "ctrl+shift+space");
  assert.equal(core.normalizeHotkeySpec("ctrl+c", "alt+q"), "alt+q");
  assert.equal(core.normalizeHotkeySpec("a", "alt+q"), "alt+q");
  assert.equal(core.normalizeHotkeySpec("f9", "alt+q"), "f9");
  assert.equal(core.formatHotkeyLabel("ctrl+alt+space"), "Ctrl+Alt+Space");
  assert.equal(core.formatHotkeyLabel("none"), "已关闭");

  assert.equal(core.eventToHotkeySpec({ code: "ControlLeft", key: "Control", ctrlKey: true }), null);

  const rec = plain(core.eventToHotkeySpec({ code: "KeyW", key: "w", altKey: true, ctrlKey: true }));
  assert.deepStrictEqual(rec, { ok: true, spec: "ctrl+alt+w", disabled: false });

  const bad = plain(core.eventToHotkeySpec({ code: "KeyC", key: "c", ctrlKey: true }));
  assert.equal(bad.ok, false);

  assert.equal(core.matchHotkeyEvent({ code: "Digit1", key: "1", altKey: true }, "alt+1"), true);
  assert.equal(core.matchHotkeyEvent({ code: "Digit2", key: "2", altKey: true }, "alt+1"), false);
  assert.equal(core.matchHotkeyEvent({ code: "F9", key: "F9" }, "none"), false);
});
