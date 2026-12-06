"use strict";
const $ = s => document.querySelector(s);
const $$ = s => [...document.querySelectorAll(s)];
const esc = s => String(s ?? "").replace(/[&<>"]/g, c => ({"&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;"}[c]));
const J = s => { try { return JSON.parse(s); } catch (e) { return {}; } };

// ---------------- icons (line style) ----------------
const P = {
  menu: '<path d="M4 6h16M4 12h16M4 18h16"/>',
  chat: '<path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>',
  mic: '<rect x="9" y="2" width="6" height="12" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v4"/>',
  cpu: '<rect x="5" y="5" width="14" height="14" rx="2"/><rect x="9" y="9" width="6" height="6"/><path d="M9 2v3M15 2v3M9 19v3M15 19v3M19 9h3M19 15h3M2 9h3M2 15h3"/>',
  note: '<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6M16 13H8M16 17H8"/>',
  gear: '<path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"/>',
  power: '<path d="M12 2v10"/><path d="M18.4 6.6a9 9 0 1 1-12.8 0"/>',
  up: '<path d="M12 19V5M5 12l7-7 7 7"/>',
  stop: '<rect x="6" y="6" width="12" height="12" rx="2"/>',
  vol: '<path d="M11 5 6 9H2v6h4l5 4V5z"/><path d="M15.5 8.5a5 5 0 0 1 0 7M19 5a9 9 0 0 1 0 14"/>',
  copy: '<rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>',
  trash: '<path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6"/>',
  check: '<path d="M20 6 9 17l-5-5"/>',
  x: '<path d="M18 6 6 18M6 6l12 12"/>',
  play: '<path d="M7 4v16l13-8z"/>',
  music: '<path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  bell: '<path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0"/>',
  phone: '<path d="M22 16.9v3a2 2 0 0 1-2.2 2 19.8 19.8 0 0 1-8.6-3.1 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.1 4.2 2 2 0 0 1 4.1 2h3a2 2 0 0 1 2 1.7c.1 1 .4 1.9.7 2.8a2 2 0 0 1-.5 2.1L8.1 9.9a16 16 0 0 0 6 6l1.3-1.3a2 2 0 0 1 2.1-.4c.9.3 1.8.6 2.8.7a2 2 0 0 1 1.7 2z"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="m21 21-4.3-4.3"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  spark: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z"/>',
  user: '<path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/>',
  alert: '<path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0zM12 9v4M12 17h.01"/>',
  down: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  bolt: '<path d="M13 2 3 14h9l-1 8 10-12h-9z"/>',
  unlock: '<rect x="3" y="11" width="18" height="11" rx="2"/><path d="M7 11V7a5 5 0 0 1 9.9-1"/>',
  battery: '<rect x="2" y="7" width="16" height="10" rx="2"/><path d="M22 11v2"/>',
  bookmark: '<path d="M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z"/>',
  pause: '<path d="M8 5v14M16 5v14"/>',
  wave: '<path d="M2 12h2M6 8v8M10 5v14M14 8v8M18 10v4M22 12h0"/>',
  globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"/>',
  image: '<rect x="3" y="3" width="18" height="18" rx="2"/><circle cx="8.5" cy="8.5" r="1.5"/><path d="m21 15-5-5L5 21"/>',
};
const icon = (n, cls) => `<svg viewBox="0 0 24 24"${cls ? ` class="${cls}"` : ""}>${P[n] || ""}</svg>`;
$$("[data-i]").forEach(e => e.innerHTML = icon(e.dataset.i));
$("#histBtn").innerHTML = icon("menu");
$("#micBtn").innerHTML = icon("mic");
$("#sendBtn").innerHTML = icon("up");
$("#attachBtn").innerHTML = icon("image");
$("#agentBtn").innerHTML = icon("globe");
$("#addNoteBtn").innerHTML = icon("plus");
$("#bigIcon").innerHTML = icon("power");
$("#talkBtn").innerHTML = icon("mic") + "Talk now";
$("#trainBtn").innerHTML = icon("user") + "Train my voice";

let S = {}, M = {}, curTab = "chat", streaming = null, listening = false, filter = "all";
let chatId = localStorage.getItem("chat") || newId();
function newId() { return "c" + Date.now(); }
function toast(t, ms) { const e = $("#toast"); e.textContent = t; e.classList.add("show"); clearTimeout(e._t); e._t = setTimeout(() => e.classList.remove("show"), ms || 2600); }
const gb = b => (b / 1e9).toFixed(b >= 1e10 ? 0 : 1) + " GB";
const mb = b => Math.round(b / 1048576) + " MB";

// ---------------- theme ----------------
function applyTheme() {
  const t = S.settings?.theme || "system";
  const dark = t === "dark" || (t === "system" && (S.dark ?? matchMedia("(prefers-color-scheme: dark)").matches));
  document.documentElement.dataset.theme = dark ? "dark" : "light";
}

// ---------------- native events ----------------
window.onNative = (ev, d) => {
  switch (ev) {
    case "who": if (d.chat === chatId) streamWho(d.name, d.role, d.loading); break;
    case "restart": if (d.chat === chatId && streaming) { streaming.text = ""; streaming.body.innerHTML = ""; } break;
    case "tok": if (d.chat === chatId) streamAdd(d.t); break;
    case "done": if (d.chat === chatId) streamDone(d.text, d.act);
      if (d.chat === "voice") { $("#vReply").textContent = d.text; $("#wave").classList.add("hide"); }
      refreshTop(); break;
    case "heard":
      if (d.final) { setListening(false); if (!d.text) toast("Didn't catch that"); else if (curTab === "chat") { addMsg("user", d.text); streamStart(); } }
      else if (curTab === "chat") $("#inp").value = d.text;
      if (curTab === "voice") { $("#vHeard").textContent = d.text ? "“" + d.text + "”" : ""; if (d.final) { $("#wave").classList.add("hide"); $("#vStatus").textContent = d.text ? "Thinking…" : "Didn't catch that"; } }
      break;
    case "model": refreshTop(); if (curTab === "models") loadModels();
      if (d.state === "error") toast("Couldn't load that model. Try a smaller one."); break;
    case "dl": updateDl(d); break;
    case "dlDone": if (d.error && d.error !== "Paused") toast(d.error); else if (d.ok) toast("Download complete"); loadModels(); refreshTop(); if (d.id === "kokoro" && !$("#sheet").classList.contains("hide")) openVoices(); break;
    case "power": refreshTop(); if (d.error) powerError(d.error); break;
    case "voice": voiceEvent(d); break;
    case "enroll": enrollEvent(d); break;
    case "notes": if (curTab === "notes") loadNotes(); break;
    case "profile": renderAboutSummary(d); break;
    case "profileLearned": learned(d); break;
    case "perms": refreshTop(); break;
    case "toastMsg": toast(d.text, 4000); break;
    case "attached": attached = d.thumb; $("#attachImg").src = d.thumb; $("#attachPrev").classList.remove("hide"); break;
    case "agentStep": if (d.chat === chatId) { const e = document.createElement("div"); e.className = "m step"; e.innerHTML = icon("globe") + "<span>" + esc(d.text) + "</span>"; $("#msgs").insertBefore(e, streaming ? streaming.el : null); scrollEnd(); } break;
    case "agentStart": if (d.chat === chatId) {
        const e = document.createElement("div"); e.className = "m step watchRow";
        e.innerHTML = icon("globe") + "<span>Working in the background</span><button class='watchBtn'>Watch</button>";
        e.querySelector("button").onclick = (ev) => { const on = ev.target.textContent === "Watch"; PA.watchAgent(on); };
        $("#msgs").insertBefore(e, streaming ? streaming.el : null); scrollEnd();
      } break;
    case "agentWatch": document.querySelectorAll(".watchBtn").forEach(b => b.textContent = d.on ? "Hide" : "Watch"); break;
    case "agentEnd": document.querySelectorAll(".watchRow span").forEach(s => s.textContent = "Done in the background browser"); break;
    case "assist": tab("chat"); setTimeout(micTap, 300); break;
    case "tab": tab(d.tab); break;
    case "resume": refreshTop(); if (curTab === "models") loadModels(); if (curTab === "chat" && !streaming) renderChat(); break;
  }
};
window.goBack = () => {
  if (!$("#sheet").classList.contains("hide")) { closeSheet(); return true; }
  if (curTab !== "chat") { tab("chat"); return true; }
  return false;
};

// ---------------- top bar ----------------
function refreshTop() {
  S = J(PA.state());
  applyTheme();
  const name = S.settings?.name || "Nova";
  $("#aname").textContent = name;
  $("#hello").textContent = "How can I help?";
  $("#inp").placeholder = "Message " + name;
  const sub = $("#modelName");
  const busy = S.loading;
  sub.className = "sub" + (S.model ? " ok" : busy ? " busy" : "");
  const act = S.model || S.big;
  sub.className = "sub" + (act ? " ok" : busy ? " busy" : "");
  sub.textContent = busy ? "Loading model…" : act ? modelTitle(act) + (S.on ? "" : " · assistant off") : (S.on ? "Starting…" : "Off · no model in memory");
  const cm = S.settings?.chatModel || "auto";
  $("#modelPickName").textContent = cm === "auto" ? "Auto" : modelTitle(cm);
  const sw = $("#powerSw");
  sw.setAttribute("aria-checked", S.on ? "true" : "false");
  $("#powerLbl").textContent = S.on ? "On" : "Off";
  $("#bigPower").classList.toggle("on", !!S.on);
  $("#pwLabel").textContent = S.on ? "Listening" : "Off";
  if (!S.on) { $("#vStatus").textContent = "Tap to turn on"; $("#wave").classList.add("hide"); }
  else if (!listening) $("#vStatus").textContent = "Say “Hey " + name + "”";
  if (S.profile) renderAboutSummary(S.profile);
  if (curTab === "voice") renderChecklist();
}
function modelTitle(id) { const m = (M.models || []).find(x => x.id === id); return m ? m.name : id; }

function togglePower() {
  const on = !S.on;
  const r = PA.power(on);
  if (r === "asking") toast("Allow the microphone");
  setTimeout(refreshTop, 300);
  toast(on ? "Nova is on" : "Off — models removed from memory");
}
$("#powerSw").onclick = togglePower;
$("#bigPower").onclick = togglePower;
$("#titleBtn").onclick = () => tab("models");
function powerError(e) {
  if (e === "no-voice-model") { toast("Download the speech recognition model first"); tab("models"); setTimeout(() => $("#voiceList").scrollIntoView({behavior: "smooth"}), 200); }
  else if (e === "need-mic") toast("Allow the microphone");
  else if (e === "start-failed") toast("Open the app and turn on from here");
}

// ---------------- tabs ----------------
function tab(t) {
  curTab = t;
  $$(".view").forEach(v => v.classList.toggle("hide", v.id !== "v-" + t));
  $$("#tabs button").forEach(b => b.classList.toggle("on", b.dataset.t === t));
  if (t === "models") loadModels();
  if (t === "notes") loadNotes();
  if (t === "settings") loadSettings();
  if (t === "voice") { renderChecklist(); renderTry(); }
  if (t === "chat" && !streaming) renderChat(); // keep an answer that is still being written
}
$$("#tabs button").forEach(b => b.onclick = () => tab(b.dataset.t));

// ---------------- chat ----------------
function renderChat() {
  const c = J(PA.chat(chatId));
  const box = $("#msgs"); box.innerHTML = "";
  (c.msgs || []).forEach(m => m.action ? addAction(m.content, m.act, false) : addMsg(m.role, m.content === "(photo)" ? "" : m.content, null, m.img));
  $("#empty").classList.toggle("hide", (c.msgs || []).length > 0);
  streaming = null; setBusy(false);
  scrollEnd();
}
function scrollEnd() { const b = $("#msgs"); requestAnimationFrame(() => b.scrollTop = b.scrollHeight); }

function fmt(t) {
  let think = "";
  t = t.replace(/<think>([\s\S]*?)(<\/think>|$)/, (_, a) => { think = a.trim(); return ""; }).trim();
  let h = esc(t);
  h = h.replace(/```([\s\S]*?)```/g, (_, c) => "<pre>" + c.replace(/^\w*\n/, "") + "</pre>");
  h = h.replace(/`([^`\n]+)`/g, "<code>$1</code>");
  h = h.replace(/\*\*([^*\n]+)\*\*/g, "<b>$1</b>");
  h = h.replace(/^#{1,4}\s*(.+)$/gm, "<b>$1</b>");
  h = h.replace(/^\s*[-*]\s+/gm, "• ");
  h = h.replace(/([؀-ۿ][؀-ۿ\sً-ٟ،؟]*)/g, '<span class="rtl">$1</span>');
  return (think ? '<div class="think">' + esc(think) + "</div>" : "") + h;
}

function addMsg(role, text, who, img) {
  $("#empty").classList.add("hide");
  const d = document.createElement("div");
  d.className = "m " + (role === "user" ? "user" : "ai");
  if (role === "user") { d.textContent = text; if (img) { const im = document.createElement("img"); im.src = img; d.prepend(im); } }
  else { d.innerHTML = (who || "") + `<div class="body">${fmt(text)}</div>`; addTools(d, text); }
  $("#msgs").appendChild(d); scrollEnd();
  return d;
}
function addTools(d, text) {
  const t = document.createElement("div"); t.className = "tools";
  t.innerHTML = `<button aria-label="Read aloud">${icon("vol")}</button><button aria-label="Copy">${icon("copy")}</button>`;
  t.children[0].onclick = () => PA.speak(text.replace(/<think>[\s\S]*?<\/think>/, ""));
  t.children[1].onclick = () => { navigator.clipboard?.writeText(text); toast("Copied"); };
  d.appendChild(t);
}
const ACT_ICON = {play: "music", open: "grid", alarm: "clock", alarms: "clock", timer: "clock", call: "phone", message: "chat", whatsapp: "chat",
  search: "search", remind: "bell", note: "note", notes: "note", time: "clock", date: "clock", battery: "battery", torch: "bolt",
  pause: "pause", resume: "play", next: "play", prev: "play", volup: "vol", voldown: "vol", off: "power", hush: "x"};
function addAction(text, act, live) {
  $("#empty").classList.add("hide");
  const d = document.createElement("div");
  d.className = "m act";
  d.innerHTML = `<span class="ic">${icon(ACT_ICON[act?.type] || "check")}</span><span>${esc(text)}</span>`;
  if (live && act?.confirm) {
    d.classList.add("confirm");
    const yn = document.createElement("div"); yn.className = "yn";
    yn.innerHTML = '<button class="no">Cancel</button><button class="yes">Confirm</button>';
    yn.querySelector(".yes").onclick = () => { yn.remove(); PA.confirm(chatId, true); streamStart(); };
    yn.querySelector(".no").onclick = () => { yn.remove(); PA.confirm(chatId, false); streamStart(); };
    d.appendChild(yn);
  }
  $("#msgs").appendChild(d); scrollEnd();
}
const ROLE = {fast: "Fast", smart: "Thinking", uncensored: "Uncensored", chosen: "", vision: "Vision", agent: "Web agent"};
function streamStart() {
  const d = document.createElement("div"); d.className = "m ai";
  d.innerHTML = '<div class="who"></div><div class="body cursor"></div>';
  $("#msgs").appendChild(d);
  streaming = {el: d, body: d.querySelector(".body"), who: d.querySelector(".who"), text: "", whoHtml: ""};
  setBusy(true); scrollEnd();
}
function streamWho(name, role, loading) {
  if (!streaming) streamStart();
  streaming.whoHtml = `<div class="who">${esc(name)}${ROLE[role] ? ` <span class="tag">${ROLE[role]}</span>` : ""}</div>`;
  streaming.who.outerHTML = streaming.whoHtml;
  streaming.who = streaming.el.querySelector(".who");
  if (loading) streaming.body.innerHTML = `<span class="muted">Loading ${esc(name)}… the first answer takes a few seconds</span>`;
  else if (role === "uncensored") streaming.body.textContent = "Switching to the uncensored model…";
}
function streamAdd(t) {
  if (!streaming) streamStart();
  if (!streaming.text) streaming.body.innerHTML = "";
  streaming.text += t;
  const s = streaming.text.trimStart();
  streaming.body.innerHTML = s.startsWith("{") ? '<span class="muted">Working…</span>' : fmt(streaming.text);
  scrollEnd();
}
function streamDone(text, act) {
  const who = streaming?.whoHtml || "";
  if (streaming) { streaming.el.remove(); streaming = null; }
  setBusy(false);
  if (act) addAction(text, act, true);
  else if (text) addMsg("ai", text, who);
}
function setBusy(b) { const s = $("#sendBtn"); s.classList.toggle("stop", b); s.innerHTML = icon(b ? "stop" : "up"); }

let attached = null, agentMode = false;
function sendTap() {
  if (streaming) { PA.stop(); return; }
  const t = $("#inp").value.trim();
  if (!t && !attached) return;
  $("#inp").value = ""; grow($("#inp"));
  if (attached) {
    localStorage.setItem("chat", chatId);
    addMsg("user", t || "", null, attached);
    $("#attachPrev").classList.add("hide"); attached = null;
    streamStart(); PA.sendImage(chatId, t);
    return;
  }
  if (agentMode) {
    localStorage.setItem("chat", chatId);
    addMsg("user", "🌐 " + t); streamStart(); PA.agent(chatId, t);
    agentMode = false; $("#agentBtn").classList.remove("on"); $("#inp").placeholder = "Message " + (S.settings?.name || "Nova");
    return;
  }
  send(t);
}
$("#attachBtn").onclick = () => PA.pickImage();
$("#attachX").onclick = () => { attached = null; PA.clearImage(); $("#attachPrev").classList.add("hide"); };
$("#agentBtn").onclick = () => {
  agentMode = !agentMode;
  $("#agentBtn").classList.toggle("on", agentMode);
  $("#inp").placeholder = agentMode ? "What should I do on the web?" : "Message " + (S.settings?.name || "Nova");
  toast(agentMode ? "Web agent: I'll use the browser for your next message" : "Web agent off");
  if (agentMode) $("#inp").focus();
};
$("#sendBtn").onclick = sendTap;
function send(t) { localStorage.setItem("chat", chatId); addMsg("user", t); streamStart(); PA.send(chatId, t); }
function quick(t) {
  if (t.endsWith(": ")) { $("#inp").value = t; $("#inp").focus(); grow($("#inp")); return; }
  tab("chat"); send(t);
}
$$("[data-q]").forEach(b => b.onclick = () => quick(b.dataset.q));
$("#inp").addEventListener("input", e => grow(e.target));
$("#inp").addEventListener("keydown", e => { if (e.key === "Enter" && !e.shiftKey && !matchMedia("(pointer:coarse)").matches) { e.preventDefault(); sendTap(); } });
function grow(el) { el.style.height = "auto"; el.style.height = Math.min(el.scrollHeight, 140) + "px"; }

function micTap() {
  if (listening) { PA.stopListening(); setListening(false); return; }
  localStorage.setItem("chat", chatId);
  const r = PA.listen(chatId, !!S.settings?.speak);
  if (r === "ok") setListening(true);
  else if (r === "need-mic") toast("Allow the microphone");
  else if (r === "no-voice-model") { toast("Download the speech recognition model (37 MB)"); tab("models"); }
  else toast("Microphone problem");
}
$("#micBtn").onclick = micTap;
function setListening(b) { listening = b; $("#micBtn").classList.toggle("live", b); if (!b && curTab === "chat") $("#inp").value = ""; }
function newChat() { chatId = newId(); localStorage.setItem("chat", chatId); renderChat(); }
function openHistory() {
  const list = J(PA.chats()).sort((a, b) => b.time - a.time);
  let h = `<div class="sheet-head"><h3>Chats</h3><button class="btn primary" id="newChatBtn" style="margin:0;height:36px">${icon("plus")}New chat</button></div><div class="group hist" style="margin-top:12px">`;
  if (!list.length) h += '<div class="item"><div class="tx"><small>No chats yet</small></div></div>';
  list.forEach(c => h += `<div class="item ${c.id === chatId ? "cur" : ""}" data-id="${esc(c.id)}"><span class="ic">${icon(c.id === "voice" ? "mic" : "chat")}</span><div class="tx"><b>${esc(c.id === "voice" ? "Voice" : c.title)}</b><small>${new Date(c.time).toLocaleString([], {dateStyle: "medium", timeStyle: "short"})}</small></div><button class="x" data-del="${esc(c.id)}">${icon("trash")}</button></div>`);
  openSheet(h + "</div>");
  $("#newChatBtn").onclick = () => { closeSheet(); newChat(); };
  $$("#sheetBox .item[data-id]").forEach(e => e.onclick = ev => {
    const del = ev.target.closest("[data-del]");
    if (del) { PA.deleteChat(del.dataset.del); if (del.dataset.del === chatId) newChat(); openHistory(); return; }
    chatId = e.dataset.id; localStorage.setItem("chat", chatId); closeSheet(); renderChat();
  });
}
$("#histBtn").onclick = () => { if (curTab !== "chat") tab("chat"); openHistory(); };
function openSheet(h) { $("#sheetBox").innerHTML = h; $("#sheet").classList.remove("hide"); }
function closeSheet() { $("#sheet").classList.add("hide"); PA.hush && PA.hush(); }
$("#sheet").onclick = e => { if (e.target.id === "sheet") closeSheet(); };
$("#clearChatsBtn").onclick = () => { if (confirm("Delete all chats?")) { J(PA.chats()).forEach(c => PA.deleteChat(c.id)); newChat(); toast("Chats deleted"); } };

// ---------------- model picker (chat) ----------------
$("#modelPick").onclick = () => openModelPicker();
function openModelPicker() {
  if (!M.models) loadModels();
  const cur = S.settings?.chatModel || "auto", roles = M.roles || {};
  const have = (M.models || []).filter(m => m.have);
  const roleOf = id => id === roles.fast ? "Fast" : id === roles.smart ? "Smart" : id === roles.uncensored ? "Uncensored" : "";
  let h = `<h3>Chat model</h3><p class="fine" style="margin:2px 0 10px">Auto uses the fast model for quick things, the smart one for thinking, and the uncensored one when needed. Voice always uses Auto.</p><div class="group pick">`;
  h += `<div class="item ${cur === "auto" ? "cur" : ""}" data-m="auto"><span class="ic">${icon("spark")}</span><div class="tx"><b>Auto</b><small>Recommended</small></div>${cur === "auto" ? `<span class="ok">${icon("check")}</span>` : ""}</div>`;
  const free = (M.ramFreeGb || 0) + 1.0; // what's free plus the model already loaded
  have.forEach(m => { const heavy = m.size / 1e9 + 0.9 > free; h += `<div class="item ${cur === m.id ? "cur" : ""}" data-m="${esc(m.id)}"><span class="ic">${icon(m.tag === "uncensored" ? "unlock" : m.speed === "fast" ? "bolt" : "cpu")}</span><div class="tx"><b>${esc(m.name)}</b><small>${gb(m.size)} · ${esc(m.note)}${roleOf(m.id) ? " · " + roleOf(m.id) : ""}${heavy ? " · <span style=\"color:var(--warn)\">too big for free memory now</span>" : ""}</small></div>${cur === m.id ? `<span class="ok">${icon("check")}</span>` : ""}</div>`; });
  h += `</div>`;
  if (!have.length) h += `<p class="fine">No models downloaded yet. Open Models to get one.</p>`;
  openSheet(h);
  $$("#sheetBox [data-m]").forEach(e => e.onclick = () => {
    const id = e.dataset.m;
    PA.saveSettings(JSON.stringify({chatModel: id}));
    closeSheet(); setTimeout(refreshTop, 150);
    const big = Number((M.models || []).find(m => m.id === id)?.size || 0) > 1.5e9;
    toast(id === "auto" ? "Auto model" : "Chat uses " + modelTitle(id) + (big ? ". First reply takes a few seconds to load." : ""));
  });
}

// ---------------- voice tab ----------------
function voiceEvent(d) {
  const st = $("#vStatus"), wave = $("#wave");
  if (d.state === "listening") { st.textContent = "Listening…"; wave.classList.remove("hide"); $("#vHeard").textContent = ""; $("#vReply").textContent = ""; }
  else if (d.state === "partial") $("#vHeard").textContent = d.text;
  else if (d.state === "heard") { st.textContent = "Thinking…"; wave.classList.add("hide"); $("#vHeard").textContent = "“" + d.text + "”"; }
  else if (d.state === "reply") { $("#vReply").textContent = d.text; st.textContent = "Speaking"; if (curTab === "chat" && chatId === "voice") renderChat(); }
  else if (d.state === "wake") { wave.classList.add("hide"); st.textContent = S.on ? "Say “Hey " + (S.settings?.name || "Nova") + "”" : "Tap to turn on"; }
  else if (d.state === "error") { wave.classList.add("hide"); powerError(d.error); }
  else if (d.state === "notyou") { st.textContent = "Heard the wake word, but not your voice"; }
}
$("#talkBtn").onclick = () => {
  const r = PA.listen("voice", true);
  if (r === "ok") voiceEvent({state: "listening"});
  else if (r === "no-voice-model") powerError("no-voice-model");
  else if (r === "need-mic") toast("Allow the microphone");
};
function renderChecklist() {
  S = J(PA.state());
  const p = S.perms || {};
  const rows = [
    ["mic", "Microphone", p.mic, () => PA.ask("mic")],
    ["wave", "Speech recognition model", S.voiceReady, () => { tab("models"); setTimeout(() => $("#voiceList").scrollIntoView(), 200); }],
    ["cpu", "AI model", !!S.model || hasAnyModel(), () => tab("models")],
    ["bell", "Notifications", p.notify, () => PA.ask("notify")],
    ["phone", "Contacts (for calls)", p.contacts, () => PA.ask("contacts")],
    ["music", "Songs on this phone", p.music, () => PA.ask("music")],
    ["grid", "Open apps by voice + listening animation", p.overlay, () => PA.ask("overlay")],
    ["wave", "Much better recognition (Whisper)", S.whisper, () => { tab("models"); setTimeout(() => $("#voiceList").scrollIntoView(), 200); }],
    ["user", "Teach “Hey Nova” my voice", S.wakeTrained, () => trainVoice()],
    ["battery", "Run in background", p.battery, () => PA.ask("battery")],
    ["spark", "Phone assistant (long-press power)", null, () => PA.ask("assistant")],
  ];
  let h = "";
  if (S.voiceReady && S.wakeOk === false) h += `<div class="item"><span class="ic">${icon("alert")}</span><div class="tx"><b>“${esc(S.wake)}” is hard to recognise</b><small>Pick another name in Settings</small></div></div>`;
  if (S.voiceReady && !S.whisper && S.settings?.useWhisper !== false) h += `<div class="item" onclick="tab('models')"><span class="ic">${icon("alert")}</span><div class="tx"><b>Words get misheard?</b><small>Download Whisper Base (60 MB) in Models. It is much more accurate than the small speech model.</small></div><button class="go">Open</button></div>`;
  rows.forEach(([ic, t, ok], i) => h += `<div class="item" data-i="${i}"><span class="ic">${icon(ic)}</span><div class="tx"><b>${t}</b></div>${ok ? `<span class="ok">${icon("check")}</span>` : `<button class="go">${ok === null ? "Open" : "Allow"}</button>`}</div>`);
  $("#checklist").innerHTML = h;
  $$("#checklist .item[data-i]").forEach(e => { const r = rows[+e.dataset.i]; if (!r[2]) e.onclick = r[3]; });
}
function hasAnyModel() { return (M.models || []).some(m => m.have); }
function renderTry() {
  const n = S.settings?.name || "Nova";
  const tries = ["Play Kun Faya Kun", "Open WhatsApp", "Set an alarm for 6:30 am", "Timer 10 minutes", "Call Mom", "Remind me to call Ali at 5 pm", "Note buy milk", "Torch on", "What time is it", "Next song", "Go to sleep"];
  $("#tryList").innerHTML = tries.map(t => `<button>Hey ${esc(n)}, ${esc(t.toLowerCase())}</button>`).join("");
  $$("#tryList button").forEach((b, i) => b.onclick = () => { tab("chat"); send(tries[i]); });
}

// ---------------- voice training ----------------
$("#trainBtn").onclick = () => trainVoice();
function trainVoice() {
  S = J(PA.state());
  const r = PA.enroll();
  if (r === "need-mic") { toast("Allow the microphone"); return; }
  if (r !== "ok") { toast("Couldn't start: " + r); return; }
  openSheet(`<h3>Teach Nova your voice</h3><p class="fine" style="margin:4px 0 14px">Hold the phone like you normally do and say <b>“Hey ${esc(S.settings?.name || "Nova")}”</b> 3 times in your normal voice, pausing after each. Nova learns exactly how <i>you</i> say it.</p>
    <div class="hero" style="padding:8px 0 4px"><div class="wave"><i></i><i></i><i></i><i></i><i></i></div><div id="enrollMsg" class="v-heard">Say it now (1 of 3)</div></div>
    <button class="btn wide" id="forgetBtn">Forget my voice</button>`);
  $("#forgetBtn").onclick = () => { PA.forgetVoice(); toast("Voice training removed"); closeSheet(); };
}
function enrollEvent(d) {
  const m = $("#enrollMsg"); if (m) m.textContent = d.msg;
  if (d.done >= d.total) { toast(d.msg, 4000); setTimeout(() => { closeSheet(); refreshTop(); if (curTab === "voice") renderChecklist(); }, 1600); }
}

// ---------------- models ----------------
$$("#mFilter button").forEach(b => b.onclick = () => { filter = b.dataset.f; $$("#mFilter button").forEach(x => x.classList.toggle("on", x === b)); renderModels(); });
function loadModels() { M = J(PA.models()); renderModels(); }
const SPEED = {fast: "Fast", ok: "Medium", slow: "Slow, phone gets hot", "?": "Unknown speed"};
function renderModels() {
  $("#devInfo").innerHTML = `<div><b>${(M.ramGb || 0).toFixed(0)} GB</b><small>RAM</small></div><div><b>${(M.ramFreeGb || 0).toFixed(1)} GB</b><small>RAM free</small></div><div><b>${(M.freeGb || 0).toFixed(0)} GB</b><small>Storage free</small></div>`;
  const roles = M.roles || {};
  const have = (M.models || []).filter(m => m.have);
  const rr = [["fast", "bolt", "Fast", "Listening, actions, quick replies"], ["smart", "spark", "Smart", "Questions that need thinking"], ["uncensored", "unlock", "Uncensored", "Used when a model refuses"]];
  $("#roles").innerHTML = rr.map(([r, ic, t, d]) => `<div class="item"><span class="ic">${icon(ic)}</span><div class="tx"><b>${t}</b><small>${roles[r] ? esc(modelTitle(roles[r])) : "Not set — " + d.toLowerCase()}</small></div></div>`).join("");
  let list = (M.models || []).filter(m => filter === "all" || (filter === "have" ? m.have : filter === "fast" ? m.speed === "fast" : filter === "heavy" ? m.speed === "slow" : m.tag === filter));
  list.sort((a, b) => (b.have - a.have));
  $("#modelList").innerHTML = list.map(m => card(m, roles)).join("") || '<p class="fine">No models here yet.</p>';
  $("#voiceList").innerHTML = (M.voice || []).map(vcard).join("");
  bindCards();
}
function card(m, roles) {
  const inUse = m.id === M.loaded || m.id === M.big;
  const tag = m.tag ? `<span class="tag ${m.tag}">${m.tag === "best" ? "Recommended" : m.tag === "test" ? "Tiny" : m.tag[0].toUpperCase() + m.tag.slice(1)}</span>` : "";
  const tooBig = M.ramGb && m.ram > M.ramGb * 0.8;
  let btns = "";
  if (m.downloading) btns = `<button class="btn" data-a="pause">${icon("pause")}Pause</button>`;
  else if (!m.have) btns = `<button class="btn primary" data-a="dl">${icon("down")}${m.done ? "Resume" : "Download"}${m.size ? " · " + gb(m.size) : ""}</button>`;
  if (m.have || m.done) btns += `<span class="grow"></span><button class="btn" data-a="del" aria-label="Delete">${icon("trash")}</button>`;
  const pct = m.size ? Math.min(100, (m.done || 0) * 100 / m.size) : 0;
  const prog = (m.downloading || (m.done && !m.have)) ? `<div class="prog"><i style="width:${pct}%"></i></div><div class="progTx"><span>${mb(m.done || 0)} of ${m.size ? mb(m.size) : "?"}</span><span>${pct.toFixed(0)}%</span></div>` : "";
  const rc = m.have ? `<div class="rolechips">${[["fast", "bolt", "Fast"], ["smart", "spark", "Smart"], ["uncensored", "unlock", "Uncensored"]].map(([r, ic, t]) => `<button data-role="${r}" class="${roles[r] === m.id ? "on" : ""}">${icon(ic)}${t}</button>`).join("")}</div>` : "";
  return `<div class="mcard ${inUse ? "active" : ""}" data-id="${esc(m.id)}">
    <div class="mtop"><b>${esc(m.name)}</b>${tag}</div>
    <div class="mmeta">${m.size ? gb(m.size) : "?"} · needs ${m.ram || "?"} GB RAM · ~${esc(String(m.tps).replace("~", ""))} words/s · ${SPEED[m.speed] || ""}</div>
    <div class="mnote">${esc(m.note)}${tooBig ? " · may not fit in memory" : ""}${inUse ? " · in memory now" : ""}</div>
    ${prog}${rc}<div class="mbtns">${btns}</div></div>`;
}
function vcard(m) {
  const pct = m.size ? Math.min(100, (m.done || 0) * 100 / m.size) : 0;
  const cur = (S.settings?.voiceModel || "en-in") === m.id;
  const b = m.have ? `<span class="ok">${icon("check")}</span><button class="x" data-a="del">${icon("trash")}</button>` : m.downloading ? `<button class="go" data-a="pause">${pct.toFixed(0)}%</button>` : `<button class="go" data-a="dl">${mb(m.size)}</button>`;
  return `<div class="item mcard" style="border:0;border-radius:0;border-bottom:1px solid var(--line)" data-id="${m.id}" data-voice="1"><span class="ic">${icon(m.id === "spk" ? "user" : "wave")}</span><div class="tx"><b>${m.name}</b><small>${cur ? "In use · " : ""}${m.note ? esc(m.note) : "offline speech-to-text"}</small></div>${b}</div>`;
}
function bindCards() {
  $$(".mcard [data-a]").forEach(b => b.onclick = () => {
    const c = b.closest(".mcard"), id = c.dataset.id, a = b.dataset.a;
    const m = (M.models || []).concat(M.voice || []).find(x => x.id === id) || {};
    if (a === "dl") {
      if (m.speed === "slow" && !confirm(m.name + " is heavy: slow (about 3–4 words a second) and the phone gets hot. Download anyway?")) return;
      if (m.size && M.freeGb && m.size / 1e9 > M.freeGb - 0.3) { toast("Not enough storage"); return; }
      PA.download(id); toast("Downloading " + (m.name || "")); setTimeout(loadModels, 400);
    } else if (a === "pause") { PA.pause(id); setTimeout(loadModels, 800); }
    else if (a === "del") { if (confirm("Delete " + (m.name || id) + "?")) { PA.deleteModel(id); setTimeout(loadModels, 300); } }
  });
  $$(".mcard [data-role]").forEach(b => b.onclick = () => {
    const id = b.closest(".mcard").dataset.id, r = b.dataset.role;
    const cur = (M.roles || {})[r];
    const mm = (M.models || []).find(x => x.id === id) || {};
    if (r === "fast" && mm.size > 1.5e9) { toast("Fast must be a small model (under 1.5 GB). It stays in memory all the time, and a big one makes Android close Nova.", 5000); return; }
    PA.setRole(r, cur === id && r !== "fast" ? "" : id);
    toast(cur === id && r !== "fast" ? "Removed" : modelTitle(id) + " → " + ({fast: "Fast", smart: "Smart", uncensored: "Uncensored"})[r]);
    setTimeout(loadModels, 300);
  });
}
function updateDl(d) {
  if (d.id === "kokoro") { const e = $("#kokoroProg"); if (e) e.textContent = Math.round(d.done * 100 / d.total) + "%"; return; }
  const c = document.querySelector(`.mcard[data-id="${d.id}"]`);
  if (!c) return;
  const pct = d.total ? d.done * 100 / d.total : 0;
  const bar = c.querySelector(".prog i"), tx = c.querySelector(".progTx");
  if (bar) { bar.style.width = pct + "%"; tx.innerHTML = `<span>${mb(d.done)} of ${mb(d.total)}</span><span>${pct.toFixed(0)}%</span>`; }
  else if (c.dataset.voice) { const g = c.querySelector(".go"); if (g) g.textContent = pct.toFixed(0) + "%"; }
  else loadModels();
}
$("#addModelBtn").onclick = () => {
  const url = prompt("Paste a Hugging Face link to a .gguf file");
  if (!url) return;
  if (!/^https:\/\/.+\.gguf(\?.*)?$/i.test(url)) { toast("It needs to be an https link ending in .gguf"); return; }
  const name = prompt("Name for this model", url.split("/").pop().replace(/\.gguf.*$/i, "")) || "";
  PA.addModel(url.replace("/blob/", "/resolve/"), name); loadModels(); toast("Added");
};

// ---------------- notes ----------------
function loadNotes() {
  const d = J(PA.notes());
  const rem = (d.reminders || []).sort((a, b) => a.at - b.at);
  $("#remList").innerHTML = rem.length ? rem.map(r => `<div class="item"><span class="ic">${icon("bell")}</span><div class="tx"><b>${esc(r.text)}</b><small>${new Date(r.at).toLocaleString([], {weekday: "short", hour: "numeric", minute: "2-digit"})}</small></div><button class="x" data-r="${r.id}">${icon("trash")}</button></div>`).join("")
    : `<div class="item"><div class="tx"><small>Say “Hey ${esc(S.settings?.name || "Nova")}, remind me to … in 10 minutes”</small></div></div>`;
  const notes = d.notes || [];
  $("#noteList").innerHTML = notes.length ? notes.map(n => `<div class="item"><span class="ic">${icon("note")}</span><div class="tx"><b style="font-weight:400">${esc(n.text)}</b><small>${new Date(n.time).toLocaleDateString()}</small></div><button class="x" data-n="${n.id}">${icon("trash")}</button></div>`).join("")
    : `<div class="item"><div class="tx"><small>Say “note buy milk”</small></div></div>`;
  $$("[data-r]").forEach(b => b.onclick = () => PA.deleteReminder(b.dataset.r));
  $$("[data-n]").forEach(b => b.onclick = () => PA.deleteNote(b.dataset.n));
}
$("#addNoteBtn").onclick = () => { const v = $("#noteInp").value.trim(); if (!v) return; PA.addNote(v); $("#noteInp").value = ""; };

// ---------------- settings ----------------
const SKEYS = ["onlyMe", "useWhisper", "useHeadsetMic", "name", "system", "music", "speak", "aiActions", "strictWake", "voiceModel", "battery", "threads", "ctx", "temp", "autoSwitch", "learn", "lowRam", "expressive", "speechRate", "speechPitch", "theme"];
function loadSettings() {
  S = J(PA.state());
  const s = S.settings || {};
  SKEYS.forEach(k => { const el = $("#s-" + k); if (!el) return; if (el.type === "checkbox") el.checked = !!s[k]; else el.value = s[k] ?? el.value; });
  labels();
  $("#wakeCheck").innerHTML = !S.voiceReady ? "" : S.wakeOk ? `“Hey ${esc(S.wake)}” will work` : `The speech model may not know “${esc(S.wake)}”. Try Nova, Max, Sam, Jarvis…`;
  renderAboutSummary(S.profile || {});
  const v = J(PA.voices()), cur = (v.list || []).find(x => x.id === v.current);
  $("#voiceSummary").textContent = cur ? `${cur.name} · ${cur.gender === "f" ? "Female" : cur.gender === "m" ? "Male" : ""} · ${cur.engine === "natural" ? "Natural" : "Phone"}` : "Phone default";
}
function labels() {
  $("#batV").textContent = $("#s-battery").value == 0 ? "never" : $("#s-battery").value + "%";
  $("#thrV").textContent = $("#s-threads").value;
  $("#tmpV").textContent = ($("#s-temp").value / 100).toFixed(1);
  $("#rateV").textContent = ($("#s-speechRate").value / 100).toFixed(2).replace(/0$/, "") + "×";
  $("#pitchV").textContent = ($("#s-speechPitch").value / 100).toFixed(2).replace(/0$/, "") + "×";
}
SKEYS.forEach(k => {
  const el = $("#s-" + k); if (!el) return;
  el.addEventListener("input", labels);
  el.addEventListener("change", () => {
    let v = el.type === "checkbox" ? el.checked : (el.type === "range" || k === "ctx") ? parseInt(el.value) : el.value;
    if (k === "name") { v = String(v).trim().replace(/[^A-Za-z ]/g, "") || "Nova"; el.value = v; }
    PA.saveSettings(JSON.stringify({[k]: v}));
    setTimeout(() => { refreshTop(); if (curTab === "settings") loadSettings(); }, 300);
    toast("Saved");
  });
});
$$("[data-ask]").forEach(b => b.onclick = () => PA.ask(b.dataset.ask));

// ---------------- voices ----------------
let vFilter = "all";
$("#voiceBtn").onclick = () => openVoices();
function openVoices() {
  const v = J(PA.voices());
  const k = v.kokoro || {};
  const list = (v.list || []).filter(x => vFilter === "all" || x.gender === vFilter);
  const nat = list.filter(x => x.engine === "natural"), ph = list.filter(x => x.engine === "phone");
  const row = x => `<div class="item ${x.id === v.current ? "cur" : ""}" data-v="${esc(x.id)}" data-nat="${x.engine === "natural" ? 1 : 0}"><span class="g">${x.gender === "f" ? "F" : x.gender === "m" ? "M" : "–"}</span><div class="tx"><b>${esc(x.name)}</b><small>${esc(x.accent)}${x.gender ? " · " + (x.gender === "f" ? "Female" : "Male") : ""}</small></div><button class="x" data-prev="${esc(x.id)}" aria-label="Preview">${icon("play")}</button>${x.id === v.current ? `<span class="ok">${icon("check")}</span>` : ""}</div>`;
  let h = `<h3>Voice</h3><p class="fine" style="margin:2px 0 8px">Natural voices sound like a real person and work offline. Expressive tone changes speed and pitch to fit each reply (happy, gentle, serious…).</p>
    <div class="seg" style="margin:6px 0 10px">${[["all", "All"], ["f", "Female"], ["m", "Male"]].map(([f, t]) => `<button data-vf="${f}" class="${vFilter === f ? "on" : ""}">${t}</button>`).join("")}</div>
    <h3 class="sec" style="margin-top:8px">Natural voices</h3>`;
  if (!k.have) h += `<div class="group"><div class="item"><span class="ic">${icon("spark")}</span><div class="tx"><b>Download natural voices</b><small>26 voices · ${mb(k.size || 0)} · one time</small></div>${k.downloading ? `<span class="go" id="kokoroProg">${Math.round((k.done || 0) * 100 / (k.size || 1))}%</span>` : `<button class="go" id="kokoroDl">${k.done ? "Resume" : "Get"}</button>`}</div></div>`;
  h += `<div class="group vlist" style="${k.have ? "" : "opacity:.55;pointer-events:none;margin-top:8px"}">${nat.map(row).join("")}</div>`;
  h += `<h3 class="sec">Phone voices</h3><div class="group vlist">${ph.map(row).join("") || '<div class="item"><div class="tx"><small>No offline phone voices found</small></div></div>'}</div>`;
  openSheet(h);
  $$("[data-vf]").forEach(b => b.onclick = () => { vFilter = b.dataset.vf; openVoices(); });
  const kd = $("#kokoroDl"); if (kd) kd.onclick = () => { PA.download("kokoro"); toast("Downloading natural voices"); setTimeout(openVoices, 500); };
  $$("#sheetBox [data-prev]").forEach(b => b.onclick = e => {
    e.stopPropagation();
    const it = b.closest(".item");
    PA.previewVoice(b.dataset.prev, "Hi, I'm " + (S.settings?.name || "Nova") + ". This is how I sound. Great to meet you!");
    toast(it.dataset.nat === "1" ? "Preparing natural voice…" : "Playing preview", 1500);
  });
  $$("#sheetBox [data-v]").forEach(e => e.onclick = () => { PA.setVoice(e.dataset.v); openVoices(); loadSettings(); toast("Voice changed"); });
}

// ---------------- about me ----------------
function renderAboutSummary(st) {
  const used = st.used || 0, limit = st.limit || 2000;
  const pct = Math.min(100, used * 100 / limit);
  const m = $("#aboutMeter"); if (m) { m.style.width = pct + "%"; m.parentElement.className = "meter" + (st.full ? " full" : st.near ? " near" : ""); }
  const sm = $("#aboutSummary"); if (sm) sm.textContent = used ? `${Math.round(pct)}% of memory used${st.full ? " — full" : st.near ? " — almost full" : ""}` : "Nothing saved yet";
}
$("#aboutBtn").onclick = () => openAbout();
function openAbout() {
  const st = J(PA.profile()), data = st.data || {};
  const pct = Math.min(100, (st.used || 0) * 100 / (st.limit || 2000));
  let h = `<div class="sheet-head"><h3>About me</h3><button class="btn" id="pAddSec" style="margin:0;height:34px">${icon("plus")}Section</button></div>
    <p class="fine" style="margin:4px 0">Nova fills this in by itself when you tell it about yourself, and uses it in every answer. You can edit anything. It never leaves this phone.</p>
    <div class="usage"><div class="meter ${st.full ? "full" : st.near ? "near" : ""}"><i style="width:${pct}%"></i></div><span>${st.used || 0} / ${st.limit || 2000}</span></div>`;
  if (st.full) h += `<div class="banner full">${icon("alert")}<span>Memory is full. Nova can't learn anything new until you delete some items.</span></div>`;
  else if (st.near) h += `<div class="banner">${icon("alert")}<span>Memory is almost full. Delete things Nova doesn't need to remember.</span></div>`;
  const cats = Object.keys(data);
  if (!cats.length) h += `<div class="group" style="margin-top:12px"><div class="item"><span class="ic">${icon("user")}</span><div class="tx"><b>Nothing yet</b><small>Try telling Nova: “My computer has an i5 and 8 GB RAM”</small></div></div></div>`;
  cats.forEach((c, ci) => {
    h += `<div class="pcard" data-c="${ci}"><div class="ph"><input class="cn" value="${esc(c)}"><button class="x" data-delsec="${ci}">${icon("trash")}</button></div>`;
    Object.entries(data[c] || {}).forEach(([k, v]) => h += `<div class="pr"><input class="k" value="${esc(k)}"><input class="v" value="${esc(v)}"><button class="x" data-delrow>${icon("x")}</button></div>`);
    h += `<button class="add" data-addrow="${ci}">+ Add detail</button></div>`;
  });
  h += `<button class="btn primary wide" id="pSave">Save</button>`;
  openSheet(h);
  const collect = () => {
    const out = {};
    $$("#sheetBox .pcard").forEach(card => {
      const name = card.querySelector(".cn").value.trim(); if (!name) return;
      const o = {};
      card.querySelectorAll(".pr").forEach(r => { const k = r.querySelector(".k").value.trim(), v = r.querySelector(".v").value.trim(); if (k && v) o[k] = v; });
      out[name] = o;
    });
    return out;
  };
  const saveAnd = (fn) => { PA.saveProfile(JSON.stringify(collect())); fn && fn(); };
  $$("#sheetBox [data-delrow]").forEach(b => b.onclick = () => { b.closest(".pr").remove(); });
  $$("#sheetBox [data-delsec]").forEach(b => b.onclick = () => { b.closest(".pcard").remove(); });
  $$("#sheetBox [data-addrow]").forEach(b => b.onclick = () => {
    const r = document.createElement("div"); r.className = "pr";
    r.innerHTML = `<input class="k" placeholder="detail"><input class="v" placeholder="value"><button class="x" data-delrow>${icon("x")}</button>`;
    r.querySelector("[data-delrow]").onclick = () => r.remove();
    b.before(r); r.querySelector(".k").focus();
  });
  $("#pAddSec").onclick = () => { const n = prompt("Section name (e.g. Computer, Family, Work)"); if (!n) return; const d = collect(); d[n.trim()] = {}; PA.saveProfile(JSON.stringify(d)); openAbout(); };
  $("#pSave").onclick = () => saveAnd(() => { toast("Saved"); closeSheet(); refreshTop(); });
}
function learned(d) {
  renderAboutSummary(d);
  if (curTab === "chat") {
    const e = document.createElement("div"); e.className = "m learned";
    e.innerHTML = icon("bookmark") + "<span>Remembered: " + esc(d.learned.split("\n").join(", ")) + "</span>";
    e.onclick = openAbout;
    $("#msgs").appendChild(e); scrollEnd();
  } else toast("Remembered: " + d.learned.split("\n")[0]);
  if (d.full) setTimeout(() => toast("About me is full. Delete some items so Nova can keep learning.", 4500), 2700);
  else if (d.near) setTimeout(() => toast("About me is almost full.", 3500), 2700);
}

// hide the tab bar while the keyboard is open
let fullH = window.innerHeight;
window.addEventListener("resize", () => {
  if (window.innerHeight > fullH) fullH = window.innerHeight;
  document.body.classList.toggle("kb", window.innerHeight < fullH * 0.75);
  if (curTab === "chat") scrollEnd();
});

// ---------------- browser preview (no phone) ----------------
if (!window.PA) {
  const st = {on: false, model: "qwen25-15b", big: "", dark: false, profile: {used: 420, limit: 2000, near: false},
    settings: {name: "Nova", music: "auto", battery: 20, threads: 4, ctx: 2048, temp: 70, speak: true, aiActions: true, strictWake: true, voiceModel: "en-in", autoSwitch: true, learn: true, expressive: true, speechRate: 100, speechPitch: 100, theme: "system", voice: "kokoro:3"},
    perms: {mic: true, notify: true}, voiceReady: true, wakeOk: true, wake: "nova"};
  const chats = {}, prof = {Personal: {name: "Alex", city: "Pune"}, Computer: {cpu: "Intel Core i7-12700", ram: "8 GB"}};
  window.PA = {
    state: () => JSON.stringify(st), saveSettings: j => Object.assign(st.settings, JSON.parse(j)),
    power: on => { st.on = on; setTimeout(() => onNative("power", {on}), 50); return "ok"; },
    models: () => JSON.stringify({models: [], voice: [], ramGb: 8, ramFreeGb: 3.2, freeGb: 48, loaded: st.model, roles: {fast: "qwen25-15b", smart: "", uncensored: ""}}),
    chats: () => JSON.stringify(Object.values(chats)), chat: id => JSON.stringify(chats[id] || {}), deleteChat: id => delete chats[id],
    send: (id, t) => { (chats[id] ||= {id, title: t, time: Date.now(), msgs: []}).msgs.push({role: "user", content: t});
      const r = "The sky looks blue because air scatters **blue light** more than red light. This is called Rayleigh scattering."; let i = 0;
      onNative("who", {chat: id, name: "Qwen2.5 3B", role: "smart"});
      const iv = setInterval(() => { if (i < r.length) onNative("tok", {chat: id, t: r.slice(i, i += 3)}); else { clearInterval(iv); chats[id].msgs.push({role: "assistant", content: r}); onNative("done", {chat: id, text: r, act: null}); onNative("profileLearned", {used: 460, limit: 2000, learned: "Personal › city: Rajkot"}); } }, 20); },
    confirm() {}, stop() {}, speak() {}, hush() {}, listen: () => "no-voice-model", stopListening() {}, notes: () => "{}", addNote() {}, deleteNote() {}, deleteReminder() {},
    ask() {}, download() {}, pause() {}, deleteModel() {}, addModel() {}, perms: () => "{}", setRole() {},
    profile: () => JSON.stringify({used: 420, limit: 2000, near: false, data: prof}), saveProfile() {},
    voices: () => JSON.stringify({current: st.settings.voice, kokoro: {have: true, size: 155e6}, list: [
      {id: "kokoro:3", name: "Heart", gender: "f", accent: "American", engine: "natural"}, {id: "kokoro:16", name: "Michael", gender: "m", accent: "American", engine: "natural"},
      {id: "kokoro:21", name: "Emma", gender: "f", accent: "British", engine: "natural"}, {id: "kokoro:33", name: "Omega", gender: "m", accent: "Indian", engine: "natural"},
      {id: "sys:en-in-x-ahp-local", name: "Indian 1", gender: "f", accent: "Indian", engine: "phone"}]}),
    setVoice: v => st.settings.voice = v, previewVoice() {}
  };
  fetch("../models.json").then(r => r.json()).then(m => { m[3].have = true; m[6].have = true; window.PA.models = () => JSON.stringify({models: m, voice: [{id: "en-in", name: "English (India)", size: 37573330, have: true}], ramGb: 8, ramFreeGb: 3.2, freeGb: 48, loaded: "qwen25-15b", big: "", roles: {fast: "qwen25-15b", smart: "qwen25-3b", uncensored: ""}}); loadModels(); }).catch(() => {});
}

// ---------------- start ----------------
loadModels();
refreshTop();
tab(hasAnyModel() ? "chat" : "models");
