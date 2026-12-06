// 工作台邏輯
const TASKS = {
  video: [
    { id: "cut_mp4", name: "擷取 MP4", en: "CLIP", desc: "自由選取區段，輸出成新的影片", trim: true },
    { id: "to_mp3", name: "轉成 MP3", en: "EXTRACT", desc: "整支影片抽出音訊" },
    { id: "cut_mp3", name: "擷取並轉 MP3", en: "CLIP+MP3", desc: "只取選定區段並轉成 MP3", trim: true },
    { id: "caption", name: "圖片 / 字幕", en: "CAPTION", desc: "疊加圖片與逐字字幕，輸出 MP4", trim: true, image: "opt", subs: true },
  ],
  audio: [
    { id: "img_mp4", name: "圖片轉 MP4", en: "IMG→MP4", desc: "用一張圖片搭配音訊產生影片", trim: true, image: "req" },
    { id: "caption", name: "圖片 / 字幕", en: "CAPTION", desc: "背景圖片 + 逐字字幕，輸出 MP4", trim: true, image: "opt", subs: true },
    { id: "cut_mp3", name: "擷取 MP3", en: "CLIP", desc: "選取區段輸出新的 MP3", trim: true },
  ],
};

const S = { file: null, image: null, task: null, subs: [], recId: null, timer: null };
const player = $("#player");

// ---------------- 上傳主素材
const drop = $("#drop"), fileIn = $("#fileIn");
drop.onclick = () => fileIn.click();
fileIn.onchange = () => fileIn.files[0] && loadMain(fileIn.files[0]);
["dragover", "dragenter"].forEach(e => drop.addEventListener(e, ev => { ev.preventDefault(); drop.classList.add("over"); }));
["dragleave", "drop"].forEach(e => drop.addEventListener(e, ev => { ev.preventDefault(); drop.classList.remove("over"); }));
drop.addEventListener("drop", ev => ev.dataTransfer.files[0] && loadMain(ev.dataTransfer.files[0]));

async function loadMain(file) {
  const bar = $("#upbar"); bar.style.display = "block";
  try {
    const f = await uploadFile(file, p => bar.firstElementChild.style.width = p * 100 + "%");
    if (f.kind === "image") throw new Error("主素材請上傳 mp3 / mp4，圖片請在步驟 03 加入");
    S.file = f; S.task = null; S.subs = []; renderSubs();
    $("#fBadge").textContent = f.kind === "video" ? "MP4" : "MP3";
    $("#fBadge").className = "badge " + (f.kind === "video" ? "" : "mp3");
    $("#fName").textContent = f.name;
    $("#fMeta").textContent = `${fmtTime(f.duration)} ・ ${fmtSize(f.size)}` + (f.kind === "video" ? ` ・ ${f.width}×${f.height}` : "");
    player.src = `/files/uploads/${f.id}`;
    $("#stage").className = "stage " + (f.kind === "audio" ? "audio" : "");
    drop.style.display = "none"; $("#fileCard").style.display = "block";
    ["#p2"].forEach(s => $(s).style.display = "block");
    $("#p3").style.display = $("#p4").style.display = "none";
    resetJobUI();
    renderTasks();
    $("#p2").scrollIntoView({ behavior: "smooth", block: "start" });
  } catch (e) { alert(e.message); }
  bar.style.display = "none"; bar.firstElementChild.style.width = "0"; fileIn.value = "";
}
$("#fReset").onclick = () => {
  S.file = null; player.removeAttribute("src"); player.load();
  drop.style.display = ""; $("#fileCard").style.display = "none";
  ["#p2", "#p3", "#p4"].forEach(s => $(s).style.display = "none");
};

// ---------------- 任務
function renderTasks() {
  const box = $("#tasks"); box.innerHTML = "";
  TASKS[S.file.kind].forEach(t => {
    const b = document.createElement("button");
    b.className = "task"; b.innerHTML = `<em>${t.en}</em><b>${t.name}</b><small>${t.desc}</small>`;
    b.onclick = () => pickTask(t, b);
    box.appendChild(b);
  });
}
function pickTask(t, btn) {
  S.task = t;
  $$(".task").forEach(x => x.classList.toggle("on", x === btn));
  $("#p3").style.display = $("#p4").style.display = "block";
  $("#p3").style.display = "block";
  $("#fadeVidRow").style.display = t.id === "to_mp3" || t.id === "cut_mp3" ? "none" : "";
  $("#secTrim").style.display = t.trim ? "" : "none";
  $("#secImage").style.display = t.image ? "" : "none";
  $("#secSubs").style.display = t.subs ? "" : "none";
  $("#imgTitle").textContent = S.file.kind === "video" ? "疊加圖片（可略）" : (t.image === "req" ? "背景圖片（必選）" : "背景圖片（可略）");
  $("#imgHint").textContent = S.file.kind === "video"
    ? "圖片會縮小後疊在影片右上角（浮水印 / Logo）。"
    : "圖片會置中縮放為 1280×720；不選則使用墨黑背景。";
  if (t.trim) initTrim();
  $("#cap").style.display = t.subs ? "" : "none";
  resetJobUI();
}

// ---------------- 擷取區段
const tS = $("#tStart"), tE = $("#tEnd"), rS = $("#rStart"), rE = $("#rEnd");
function initTrim() {
  const d = S.file.duration || 1;
  [rS, rE].forEach(r => r.max = d);
  setTrim(0, d);
}
function setTrim(a, b) {
  const d = S.file.duration;
  a = Math.min(Math.max(0, a), d); b = Math.min(Math.max(0, b), d);
  rS.value = a; rE.value = b; tS.value = fmtTime(a); tE.value = fmtTime(b);
  const len = b - a;
  $("#trimInfo").textContent = len > 0 ? `輸出長度約 ${fmtTime(len)}` : "⚠ 結束時間必須大於開始時間";
}
const trimVals = () => [parseFloat(rS.value), parseFloat(rE.value)];
rS.oninput = () => { const [, b] = trimVals(); setTrim(parseFloat(rS.value), b); player.currentTime = parseFloat(rS.value); };
rE.oninput = () => { const [a] = trimVals(); setTrim(a, parseFloat(rE.value)); player.currentTime = parseFloat(rE.value); };
tS.onchange = () => { const v = parseTime(tS.value); setTrim(isNaN(v) ? 0 : v, trimVals()[1]); };
tE.onchange = () => { const v = parseTime(tE.value); setTrim(trimVals()[0], isNaN(v) ? S.file.duration : v); };
$("#setStart").onclick = () => setTrim(player.currentTime, trimVals()[1]);
$("#setEnd").onclick = () => setTrim(trimVals()[0], player.currentTime);
$("#playSel").onclick = () => {
  const [a, b] = trimVals(); player.currentTime = a; player.play();
  const stop = () => { if (player.currentTime >= b) { player.pause(); player.removeEventListener("timeupdate", stop); } };
  player.addEventListener("timeupdate", stop);
};

// ---------------- 圖片
const imgIn = $("#imgIn");
$("#imgBtn").onclick = () => imgIn.click();
imgIn.onchange = async () => {
  const f = imgIn.files[0]; if (!f) return;
  $("#imgName").textContent = "上傳中…";
  try {
    const r = await uploadFile(f, () => {});
    if (r.kind !== "image") throw new Error("請選擇圖片檔");
    S.image = r; $("#imgName").textContent = f.name;
    $("#imgPrev").src = `/files/uploads/${r.id}`; $("#imgPrev").style.display = "block";
    $("#imgClear").style.display = "";
  } catch (e) { alert(e.message); $("#imgName").textContent = "尚未選擇"; }
  imgIn.value = "";
};
$("#imgClear").onclick = () => {
  S.image = null; $("#imgPrev").style.display = "none"; $("#imgName").textContent = "尚未選擇"; $("#imgClear").style.display = "none";
};

// ---------------- 字幕
function renderSubs() {
  const box = $("#subs");
  box.innerHTML = S.subs.map((s, i) => `
    <div class="sub" data-i="${i}">
      <div class="t">
        <div><label class="f">開始</label><input type="text" data-k="start" value="${fmtTime(s.start)}"></div>
        <div><label class="f">結束</label><input type="text" data-k="end" value="${fmtTime(s.end)}"></div>
        <div class="ops">
          <button class="btn alt sm" data-op="ss" title="開始＝目前播放">⇤</button>
          <button class="btn alt sm" data-op="se" title="結束＝目前播放">⇥</button>
          <button class="btn alt sm" data-op="del" title="刪除">✕</button>
        </div>
      </div>
      <input type="text" class="tx" data-k="text" placeholder="字幕文字" value="${esc(s.text)}">
    </div>`).join("") || `<p class="hint">還沒有字幕。按「新增字幕」，或匯入 SRT / 批次貼上。</p>`;
}
$("#subs").addEventListener("input", e => {
  const el = e.target, row = el.closest(".sub"); if (!row) return;
  const s = S.subs[row.dataset.i], k = el.dataset.k;
  if (k === "text") s.text = el.value;
});
$("#subs").addEventListener("change", e => {
  const el = e.target, row = el.closest(".sub"); if (!row || el.dataset.k === "text") return;
  const v = parseTime(el.value); const s = S.subs[row.dataset.i];
  if (!isNaN(v)) s[el.dataset.k] = v;
  el.value = fmtTime(s[el.dataset.k]);
});
$("#subs").addEventListener("click", e => {
  const b = e.target.closest("[data-op]"); if (!b) return;
  const i = +b.closest(".sub").dataset.i, s = S.subs[i], t = player.currentTime;
  if (b.dataset.op === "del") S.subs.splice(i, 1);
  else if (b.dataset.op === "ss") s.start = t;
  else s.end = t;
  renderSubs();
});
$("#addSub").onclick = () => {
  const d = S.file.duration, st = Math.min(player.currentTime, Math.max(0, d - 0.5));
  S.subs.push({ start: st, end: Math.min(d, st + 2.5), text: "" });
  S.subs.sort((a, b) => a.start - b.start); renderSubs();
  const row = [...$$(".sub")].find(r => S.subs[r.dataset.i].text === "");
  row && $(".tx", row).focus();
};
$("#clearSubs").onclick = () => { S.subs = []; renderSubs(); };
$("#srtBtn").onclick = () => $("#srtIn").click();
$("#srtIn").onchange = async e => {
  const f = e.target.files[0]; if (!f) return;
  const txt = (await f.text()).replace(/\r/g, "");
  const re = /(\d+:\d+:\d+[,.]\d+|\d+:\d+[,.]\d+)\s*-->\s*(\d+:\d+:\d+[,.]\d+|\d+:\d+[,.]\d+)[^\n]*\n([\s\S]*?)(?=\n\n|\n\d+\n|$)/g;
  let m, n = 0;
  while ((m = re.exec(txt))) { S.subs.push({ start: parseTime(m[1]), end: parseTime(m[2]), text: m[3].trim().replace(/<[^>]+>/g, "") }); n++; }
  S.subs.sort((a, b) => a.start - b.start); renderSubs();
  if (!n) alert("找不到可解析的字幕");
  e.target.value = "";
};
$("#bulkGo").onclick = () => {
  const lines = $("#bulkText").value.split("\n").map(s => s.trim()).filter(Boolean);
  if (!lines.length) return;
  const [a, b] = S.task && S.task.trim ? trimVals() : [0, S.file.duration];
  const w = lines.map(l => Math.max(1, l.length)), tot = w.reduce((x, y) => x + y, 0);
  let t = a;
  lines.forEach((l, i) => { const d = (b - a) * w[i] / tot; S.subs.push({ start: t, end: t + d, text: l }); t += d; });
  S.subs.sort((x, y) => x.start - y.start); renderSubs(); $("#bulkText").value = "";
};
// 播放器上的字幕預覽
player.addEventListener("timeupdate", () => {
  const t = player.currentTime;
  const cur = S.subs.find(s => t >= s.start && t < s.end && s.text.trim());
  $("#cap").textContent = cur ? cur.text : "";
  $$(".sub").forEach(r => r.classList.toggle("active", S.subs[r.dataset.i] === cur));
});

// ---------------- 輸出
function resetJobUI() {
  clearInterval(S.timer);
  $("#job").style.display = "none"; $("#err").style.display = "none"; $("#result").style.display = "none";
  $("#go").disabled = false;
}
$("#go").onclick = async () => {
  const t = S.task; if (!t) return;
  const body = { task: t.id, upload_id: S.file.id, title: $("#title").value };
  if ($("#fadeOn").checked) {
    body.fade_out = parseFloat($("#fadeSec").value) || 2;
    body.fade_video = $("#fadeVid").checked && $("#fadeVidRow").style.display !== "none";
  }
  if (t.trim) { const [a, b] = trimVals(); body.start = a; body.end = b; }
  if (t.image && S.image) body.image_id = S.image.id;
  if (t.subs) {
    body.subtitles = S.subs.filter(s => s.text.trim());
    body.karaoke = $("#karaoke").checked; body.sub_pos = $("#subPos").value; body.sub_size = $("#subSize").value;
  }
  resetJobUI();
  try {
    const { id } = await api("/api/process", { method: "POST", body });
    S.recId = id; $("#go").disabled = true; $("#job").style.display = "block";
    $("#prog").className = "prog"; setProg(0, "處理中…");
    S.timer = setInterval(poll, 700);
  } catch (e) { showErr(e.message); }
};
async function poll() {
  try {
    const r = await api(`/api/records/${S.recId}`);
    if (r.status === "running") return setProg(r.progress, "轉檔中…");
    clearInterval(S.timer); $("#go").disabled = false;
    if (r.status === "done") {
      setProg(1, "完成 ✔"); $("#prog").className = "prog done";
      $("#cancel").style.display = "none";
      const tag = r.fmt === "mp4" ? "video" : "audio";
      $("#resMedia").innerHTML = `<${tag} src="/files/outputs/${r.id}" controls></${tag}>`;
      $("#resDl").href = `/files/outputs/${r.id}?download=1`;
      $("#result").style.display = "block";
      $("#result").scrollIntoView({ behavior: "smooth", block: "nearest" });
    } else if (r.status === "error") { $("#job").style.display = "none"; showErr(r.error || "轉檔失敗"); }
    else { $("#job").style.display = "none"; }
  } catch (e) { clearInterval(S.timer); showErr(e.message); }
}
function setProg(p, txt) {
  $("#prog").firstElementChild.style.width = Math.round(p * 100) + "%";
  $("#jobPct").textContent = Math.round(p * 100) + "%"; $("#jobTxt").textContent = txt;
  $("#cancel").style.display = "";
}
function showErr(m) { const e = $("#err"); e.textContent = "✖ " + m; e.style.display = "block"; $("#go").disabled = false; }
$("#cancel").onclick = () => api(`/api/records/${S.recId}/cancel`, { method: "POST" });

// ---------------- Whisper 自動辨識
api("/api/capabilities").then(c => {
  if (c.whisper) $("#asrBox").style.display = "";
  $("#asrHint").textContent += `（模型：${c.model}）`;
}).catch(() => {});
$("#asrGo").onclick = async () => {
  const btn = $("#asrGo"), bar = $("#asrProg");
  const body = { upload_id: S.file.id, lang: $("#asrLang").value };
  if (S.task && S.task.trim) { const [a, b] = trimVals(); body.start = a; body.end = b; }
  btn.disabled = true; bar.style.display = "block"; bar.firstElementChild.style.width = "3%";
  try {
    const { id } = await api("/api/transcribe", { method: "POST", body });
    while (true) {
      await new Promise(r => setTimeout(r, 1000));
      const r = await api(`/api/transcribe/${id}`);
      bar.firstElementChild.style.width = Math.max(3, r.progress * 100) + "%";
      if (r.status === "error") throw new Error(r.error);
      if (r.status === "done") {
        if (!r.segments.length) throw new Error("沒有辨識到語音");
        if (S.subs.length && !confirm("要用辨識結果取代現有字幕嗎？（取消＝附加在後面）")) S.subs.push(...r.segments);
        else S.subs = r.segments;
        S.subs.sort((a, b) => a.start - b.start); renderSubs();
        break;
      }
    }
  } catch (e) { alert("辨識失敗：" + e.message); }
  btn.disabled = false; bar.style.display = "none";
};

$("#fadeOn").onchange = () => $("#fadeCfg").style.display = $("#fadeOn").checked ? "" : "none";
