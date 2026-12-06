// 紀錄頁邏輯
let filter = "", timer = null;
const list = $("#list");

async function load() {
  const q = encodeURIComponent($("#q").value.trim());
  const rows = await api(`/api/records?q=${q}&fmt=${filter}`);
  // 保留已展開的播放器，避免輪詢時被重設
  const open = new Set($$(".rec video[src], .rec audio[src]").map(m => m.closest(".rec").dataset.id));
  if (!rows.length) {
    list.innerHTML = `<div class="empty">還沒有輸出紀錄<br><a href="/">去工作台做第一支 →</a></div>`;
  } else {
    list.innerHTML = rows.map(r => card(r, open.has(r.id))).join("");
  }
  clearTimeout(timer);
  if (rows.some(r => r.status === "running")) timer = setTimeout(load, 1500);
}

function card(r, open) {
  const st = { done: ["ok", "完成"], error: ["bad", "失敗"], running: ["run", `處理中 ${Math.round(r.progress * 100)}%`] }[r.status] || ["", r.status];
  const tag = r.fmt === "mp4" ? "video" : "audio";
  return `<div class="rec ${r.fmt} ${r.status}" data-id="${r.id}">
    <h4><span class="badge ${r.fmt === "mp3" ? "mp3" : ""}">${r.fmt.toUpperCase()}</span><span>${esc(r.title)}</span></h4>
    <div class="src">來源：${esc(r.src_name)}</div>
    <div class="chips">
      <span class="chip ${st[0]}">${st[1]}</span>
      <span class="chip">${TASK_NAME[r.task] || r.task}</span>
      ${r.status === "done" ? `<span class="chip">${fmtTime(r.duration)}</span><span class="chip">${fmtSize(r.size)}</span>` : ""}
      <span class="chip">${r.created}</span>
    </div>
    ${r.error ? `<div class="err" style="display:block">${esc(r.error)}</div>` : ""}
    ${open ? `<${tag} src="/files/outputs/${r.id}" controls></${tag}>` : ""}
    <div class="btns">
      ${r.status === "done" ? `<button class="btn sm" data-a="play">${open ? "收起" : "▶ 試播"}</button>
      <a class="btn alt sm" href="/files/outputs/${r.id}?download=1">⬇ 下載</a>` : ""}
      <button class="btn alt sm" data-a="rename">✎ 改名</button>
      <button class="btn alt sm" data-a="del">🗑 刪除</button>
    </div></div>`;
}

list.addEventListener("click", async e => {
  const b = e.target.closest("[data-a]"); if (!b) return;
  const el = b.closest(".rec"), id = el.dataset.id;
  if (b.dataset.a === "play") {
    const m = $("video, audio", el);
    if (m) { m.pause(); m.remove(); b.textContent = "▶ 試播"; return; }
    const tag = el.classList.contains("mp4") ? "video" : "audio";
    const node = document.createElement(tag); node.src = `/files/outputs/${id}`; node.controls = true;
    $(".btns", el).before(node); node.play(); b.textContent = "收起";
  } else if (b.dataset.a === "rename") {
    const cur = $("h4 span:last-child", el).textContent;
    const t = prompt("新的名稱", cur);
    if (t && t.trim()) { await api(`/api/records/${id}`, { method: "PATCH", body: { title: t } }); load(); }
  } else if (b.dataset.a === "del") {
    if (confirm("確定刪除這筆紀錄與檔案？無法復原。")) { await api(`/api/records/${id}`, { method: "DELETE" }); load(); }
  }
});

let qt;
$("#q").oninput = () => { clearTimeout(qt); qt = setTimeout(load, 250); };
$("#seg").onclick = e => {
  const b = e.target.closest("button"); if (!b) return;
  filter = b.dataset.f; $$("#seg button").forEach(x => x.classList.toggle("on", x === b)); load();
};
load();
