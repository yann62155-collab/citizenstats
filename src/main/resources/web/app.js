"use strict";

/* ====================================================================== utilitaires */

const app = document.getElementById("app");
let SESSION = null;

const esc = s => String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const nf = new Intl.NumberFormat("fr-FR");
const num = v => v == null ? "—" : nf.format(v);
const dec = (v, d = 1) => v == null ? "—" : new Intl.NumberFormat("fr-FR", { maximumFractionDigits: d, minimumFractionDigits: 0 }).format(v);

function dur(ms) {
  if (ms == null || ms < 0) return "—";
  const min = Math.floor(ms / 60000);
  const d = Math.floor(min / 1440), h = Math.floor((min % 1440) / 60), m = min % 60;
  if (d > 0) return `${d} j ${h} h`;
  if (h > 0) return `${h} h ${String(m).padStart(2, "0")}`;
  return `${m} min`;
}
const hours = ms => ms == null ? "—" : dec(ms / 3600000, 1) + " h";
const km = cm => cm == null ? "—" : dec(cm / 100000, 2) + " km";
const hearts = v => v == null ? "—" : dec(v / 20, 1) + " cœurs";
const hh = h => h == null || h < 0 ? "—" : `${String(h).padStart(2, "0")} h`;
const fmtVal = (v, unit) => unit === "ms" ? dur(v) : unit === "cm" ? km(v) : unit === "jours" ? `${v} j` : num(v);

const MONTHS = ["janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"];
const DAYS = ["lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"];

function parseDate(s) { const [y, m, d] = s.split("-").map(Number); return new Date(Date.UTC(y, m - 1, d)); }
function iso(d) { return d.toISOString().slice(0, 10); }
function addDays(s, n) { const d = parseDate(s); d.setUTCDate(d.getUTCDate() + n); return iso(d); }
function addMonths(ym, n) { let [y, m] = ym.split("-").map(Number); m += n; while (m > 12) { m -= 12; y++; } while (m < 1) { m += 12; y--; } return `${y}-${String(m).padStart(2, "0")}`; }
function dateFr(s) { if (!s) return "—"; const d = parseDate(s); return `${DAYS[(d.getUTCDay() + 6) % 7]} ${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()}`; }
function dateShort(s) { const d = parseDate(s); return `${d.getUTCDate()}/${d.getUTCMonth() + 1}`; }
function monthFr(ym) { const [y, m] = ym.split("-").map(Number); return `${MONTHS[m - 1]} ${y}`; }
function when(ms) {
  if (!ms || ms <= 0) return "—";
  return new Date(ms).toLocaleString("fr-FR", { timeZone: "Europe/Paris", day: "2-digit", month: "2-digit", year: "numeric", hour: "2-digit", minute: "2-digit" });
}
function today() { return SESSION?.meta?.today || iso(new Date()); }
function thisMonth() { return today().slice(0, 7); }
function pct(v) {
  if (v == null) return `<span class="muted">pas de données</span>`;
  const cls = v > 0 ? "up" : v < 0 ? "down" : "";
  return `<span class="${cls}">${v > 0 ? "+" : ""}${dec(v, 1)} %</span>`;
}

async function api(path, opts) {
  const r = await fetch("/api/" + path, Object.assign({ credentials: "same-origin" }, opts || {}));
  let data = {};
  try { data = await r.json(); } catch (e) { /* vide */ }
  if (!r.ok) { const err = new Error(data.error || "Erreur " + r.status); err.status = r.status; throw err; }
  return data;
}

const parch = (title, body, extra = "") => `<section class="parch ${extra}">${title ? `<h2>${title}</h2>` : ""}${body}</section>`;
const ICONS = [["Boss", "✪"], ["vaincus", "⚔"], ["Victoires", "⚔"], ["Ratio", "⚖"], ["Morts", "☠"], ["Monstres", "☠"], ["Dégâts", "✦"],
  ["minés", "⛏"], ["posés", "⚒"], ["fabriqués", "⚒"], ["ramassés", "✋"], ["utilisés", "⚙"], ["Distance", "⛰"], ["pied", "⛰"], ["cheval", "♞"],
  ["bateau", "⚓"], ["vol", "➶"], ["nage", "≈"], ["Sauts", "⤒"], ["Dimension", "◎"], ["Temps", "⌛"], ["Heure", "⌛"], ["heures", "⌛"], ["Moyenne", "≈"],
  ["Record", "♛"], ["Maximum", "♛"], ["Connexion", "⚑"], ["connexion", "⚑"], ["Déconnexion", "⚐"], ["Joueur", "✠"], ["joueur", "✠"], ["Nouveaux", "✚"],
  ["Retours", "↺"], ["Jour", "☀"], ["jour", "☀"], ["Journée", "☀"], ["Statut", "⚜"], ["Serveur", "♜"], ["Mois", "☾"], ["absence", "☾"], ["actifs", "☼"]];
const iconOf = label => (ICONS.find(([k]) => label.includes(k)) || [null, "❖"])[1];
const tile = (label, value, sub) => `<div class="tile"><span class="ic">${iconOf(label)}</span><div><div class="v">${value}</div><div class="l">${label}</div>${sub ? `<div class="s">${sub}</div>` : ""}</div></div>`;
const kpi = (icon, label, value, sub, cls = "") => `<div class="kpi ${cls}" data-icon="${icon}"><div class="v">${value}</div><div class="l">${label}</div>${sub ? `<div class="s">${sub}</div>` : ""}</div>`;

function toast(msg) {
  const t = document.getElementById("toast");
  t.textContent = msg;
  t.classList.add("show");
  clearTimeout(toast.t);
  toast.t = setTimeout(() => t.classList.remove("show"), 1800);
}
/* Le site est en http : l'API presse-papiers moderne n'y est pas toujours permise, d'où la solution de repli. */
function copyText(text, label) {
  const done = () => toast((label || "Texte") + " copié");
  if (navigator.clipboard && window.isSecureContext) { navigator.clipboard.writeText(text).then(done, () => fallbackCopy(text, done)); return; }
  fallbackCopy(text, done);
}
function fallbackCopy(text, done) {
  const ta = document.createElement("textarea");
  ta.value = text; ta.style.position = "fixed"; ta.style.opacity = "0";
  document.body.appendChild(ta); ta.select();
  try { document.execCommand("copy"); done(); } catch (e) { prompt("Copie ce texte :", text); }
  ta.remove();
}
const head = (title, right = "") => `<div class="pagehead"><h2>${title}</h2><div class="pager">${right}</div></div>`;
const err = e => `<div class="err">${esc(e.message || e)}</div>`;
const badge = (label, css) => `<span class="badge ${esc(css)}">${esc(label)}</span>`;
const plink = name => `<a href="#/joueur/${encodeURIComponent(name)}">${esc(name)}</a>`;

/* ====================================================================== graphiques SVG */

/* Échelle « ronde » : 4 graduations entières quand c'est possible. */
function niceMax(v) {
  if (v <= 0) return 4;
  if (v <= 4) return v <= 1 ? 1 : 4;
  const raw = v * 1.08 / 4, mag = Math.pow(10, Math.floor(Math.log10(raw)));
  const step = [1, 2, 2.5, 5, 10].map(k => k * mag).find(k => k >= raw);
  return step * 4;
}

function barChart(items, opts = {}) {
  const W = 760, H = opts.h || 220, P = { l: 42, r: 10, t: 12, b: 34 };
  const vals = items.map(i => i.value ?? 0);
  const max = niceMax(Math.max(...vals, 0));
  const bw = (W - P.l - P.r) / Math.max(1, items.length);
  const y = v => H - P.b - (v / max) * (H - P.t - P.b);
  let g = "";
  for (let k = 0; k <= 4; k++) {
    const v = max * k / 4, yy = y(v);
    g += `<line class="grid" x1="${P.l}" x2="${W - P.r}" y1="${yy}" y2="${yy}"/><text x="${P.l - 5}" y="${yy + 4}" text-anchor="end">${opts.fmtAxis ? opts.fmtAxis(v) : dec(v, v < 10 ? 1 : 0)}</text>`;
  }
  const every = Math.ceil(items.length / (opts.maxLabels || 31));
  items.forEach((it, i) => {
    const v = it.value ?? 0, x = P.l + i * bw + bw * .12, w = bw * .76;
    const cls = it.value == null ? "bar off" : "bar" + (it.cls ? " " + it.cls : "");
    const hgt = it.value == null ? 3 : Math.max(0, H - P.b - y(v));
    const tip = `${it.label} : ${it.value == null ? (it.none || "pas de données") : (opts.fmt ? opts.fmt(v) : dec(v))}`;
    g += `<rect class="${cls}" x="${x}" y="${H - P.b - hgt}" width="${w}" height="${hgt}"${it.href ? ` data-href="${esc(it.href)}" style="cursor:pointer"` : ""}><title>${esc(tip)}</title></rect>`;
    if (i % every === 0) g += `<text x="${x + w / 2}" y="${H - P.b + 14}" text-anchor="middle">${esc(it.short ?? it.label)}</text>`;
    if (items.length <= 16 && it.value != null && v > 0) g += `<text class="val" x="${x + w / 2}" y="${H - P.b - hgt - 4}" text-anchor="middle">${esc(opts.label ? opts.label(v) : dec(v, v < 10 ? 1 : 0))}</text>`;
  });
  return `<svg class="chart" viewBox="0 0 ${W} ${H}" role="img">${DEFS}${g}</svg>`;
}

const DEFS = `<defs><linearGradient id="gBar" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#a3312a"/><stop offset="1" stop-color="#7d5a2a"/></linearGradient>
<linearGradient id="gArea" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="rgba(138,34,25,.35)"/><stop offset="1" stop-color="rgba(138,34,25,0)"/></linearGradient></defs>`;

function lineChart(items, opts = {}) {
  const W = 760, H = opts.h || 220, P = { l: 42, r: 14, t: 14, b: 34 };
  const vals = items.map(i => i.value).filter(v => v != null);
  const max = niceMax(Math.max(...vals, 0));
  const step = (W - P.l - P.r) / Math.max(1, items.length - 1);
  const y = v => H - P.b - (v / max) * (H - P.t - P.b);
  let g = "", path = "", pen = false, area = "", firstX = null, lastX = null;
  for (let k = 0; k <= 4; k++) {
    const v = max * k / 4, yy = y(v);
    g += `<line class="grid" x1="${P.l}" x2="${W - P.r}" y1="${yy}" y2="${yy}"/><text x="${P.l - 5}" y="${yy + 4}" text-anchor="end">${opts.fmtAxis ? opts.fmtAxis(v) : dec(v, 0)}</text>`;
  }
  items.forEach((it, i) => {
    const x = P.l + i * step;
    g += `<text x="${x}" y="${H - P.b + 14}" text-anchor="middle">${esc(it.short ?? it.label)}</text>`;
    if (it.value == null) { pen = false; return; }
    path += (pen ? "L" : "M") + x + "," + y(it.value);
    if (!pen && firstX === null) firstX = x;
    lastX = x;
    pen = true;
    g += `<circle class="dot" cx="${x}" cy="${y(it.value)}" r="4"><title>${esc(it.label + " : " + (opts.fmt ? opts.fmt(it.value) : dec(it.value)))}</title></circle>`;
  });
  if (firstX !== null && path.indexOf("M", 1) < 0) area = `<path class="area" d="${path}L${lastX},${H - P.b}L${firstX},${H - P.b}Z"/>`;
  return `<svg class="chart" viewBox="0 0 ${W} ${H}" role="img">${DEFS}${area}<path class="line" d="${path}"/>${g}</svg>`;
}

function bindChartLinks() {
  app.querySelectorAll("[data-href]").forEach(el => el.addEventListener("click", () => location.hash = el.dataset.href));
}

function hoursChart(hoursArr, key = "avg", fmt) {
  return barChart(hoursArr.map(h => ({ label: hh(h.hour), short: String(h.hour), value: h.uptimeMinutes > 0 ? h[key] : null, none: "serveur hors ligne" })),
    { fmt: fmt || (v => dec(v, 2) + " joueur(s)"), maxLabels: 24 });
}

const STATE_LABEL = { actif: "", vide: "aucune connexion", hors_ligne: "serveur hors ligne", futur: "à venir", non_suivi: "avant le suivi" };

function dailyChart(days, key = "unique", fmt) {
  return barChart(days.map(d => ({
    label: dateFr(d.date), short: dateShort(d.date),
    value: d.state === "actif" || d.state === "vide" ? (d[key] ?? 0) : null,
    none: STATE_LABEL[d.state], href: d.state === "actif" || d.state === "vide" ? "#/jour/" + d.date : null
  })), { fmt: fmt || (v => num(v) + " joueur(s)") });
}

/* ====================================================================== session */

async function loadSession() {
  try { SESSION = await api("session"); } catch (e) { SESSION = { level: "public", meta: {} }; }
  const who = document.getElementById("who");
  if (SESSION.level === "staff") who.innerHTML = `⚜ Connecté en tant que <b>staff</b><button id="logout">Déconnexion</button>`;
  else if (SESSION.name) who.innerHTML = `✒ Registre de <b>${esc(SESSION.name)}</b><button id="logout">Oublier ce navigateur</button>`;
  else who.innerHTML = `<span class="muted" style="color:var(--gold-dim)">Tape /stats en jeu pour ouvrir ton registre.</span>`;
  const online = SESSION.meta?.online;
  document.getElementById("live").innerHTML = online != null ? `<span class="dot"></span>${online} joueur${online > 1 ? "s" : ""} en jeu` : "";
  const lo = document.getElementById("logout");
  if (lo) lo.onclick = async () => { await api("logout", { method: "POST" }); await loadSession(); route(); };
}

/* ====================================================================== pages */

async function pageServeur() {
  const o = await api("overview");
  const t = o.tops;
  const topLine = (label, x) => x && x.name ? `<tr><td>${label}</td><td>${plink(x.name)}</td><td class="n">${fmtVal(x.value, x.unit)}</td></tr>` : `<tr><td>${label}</td><td colspan="2" class="muted">pas encore de données</td></tr>`;
  return head("Le royaume de Citizen") +
    `<div class="hero">
      ${kpi("✠", "Joueurs whitelistés", num(o.registered), `${num(o.joined)} déjà venus`)}
      ${kpi("☼", "Connectés en ce moment", num(o.online))}
      ${kpi("❖", "Actifs sur 7 jours", num(o.active7), `${num(o.active30)} sur 30 jours`)}
      ${kpi("♛", "Record simultané", num(o.recordConcurrent), o.recordAt ? "le " + when(o.recordAt) : "")}
      ${kpi("⌛", "Temps de jeu cumulé", dur(o.playMs))}
      ${kpi("⚑", "Connexions", num(o.connections), "depuis l'installation")}
    </div>` +
    parch("Hauts faits du royaume", `<div class="tiles">
      ${tile("Morts", num(o.deaths))}
      ${tile("Joueurs vaincus", num(o.kills))}
      ${tile("Monstres tués", num(o.mobKills))}
      ${tile("Boss vaincus", num(o.bossKills), "depuis l'installation")}
      ${tile("Blocs minés", num(o.mined))}
      ${tile("Blocs posés", num(o.placed))}
      ${tile("Distance parcourue", km(o.distanceCm))}
    </div><p class="muted">Les totaux reprennent les statistiques enregistrées par Minecraft (mises à jour à chaque sauvegarde du monde).</p>`) +
    `<div class="grid2">` +
    parch("Les illustres", `<table>${topLine("Le plus actif (30 j)", t.mostActive)}${topLine("Plus de temps de jeu", t.mostPlay)}${topLine("Plus de joueurs vaincus", t.mostKills)}${topLine("Plus de boss vaincus", t.mostBoss)}${topLine("Plus de blocs minés", t.mostMined)}</table>`) +
    parch("Les 14 derniers jours", dailyChart(o.recent) + `<p class="muted">Joueurs uniques par jour. Les barres grises signalent un serveur hors ligne. Clique sur une barre pour le détail.</p>`) +
    `</div>`;
}

async function pageClassements(month) {
  const m = month || thisMonth();
  const o = await api("leaderboards?mois=" + m);
  const order = ["actifs", "tempsDeJeu", "kills", "boss", "monstres", "mineurs", "batisseurs", "explorateurs", "mois", "semaine"];
  const boards = order.map(k => {
    const b = o[k];
    const top = b.entries.length ? b.entries[0].value : 1;
    const rows = b.entries.length ? b.entries.map(e => `<tr><td class="rank r${e.rank}">${e.rank}</td><td>${plink(e.name)}</td><td class="n bar-cell"><span class="fill" style="width:${Math.max(4, e.value / top * 100)}%"></span><span>${fmtVal(e.value, b.unit)}</span></td></tr>`).join("") : `<tr><td class="muted">Aucune donnée pour l'instant.</td></tr>`;
    return parch(esc(b.title), `<table>${rows}</table>`);
  }).join("");
  return head("Classements", `<a class="btn" href="#/classements/${addMonths(m, -1)}">◀</a><span>${monthFr(m)}</span><a class="btn" href="#/classements/${addMonths(m, 1)}">▶</a>`) +
    `<p class="note">Le mois choisi ne change que le classement « Temps de jeu du mois ». Les boss sont comptés depuis l'installation du registre.</p><div class="grid2">${boards}</div>`;
}

async function pageCalendrier(ym, selected) {
  const m = ym || thisMonth();
  const o = await api("calendar?mois=" + m);
  const lv = SESSION.meta?.calendarLevels || [1, 3, 6, 10];
  let cells = DAYS.map(d => `<div class="h">${d.slice(0, 3)}</div>`).join("");
  for (let i = 1; i < o.firstWeekday; i++) cells += `<div class="d blank"></div>`;
  for (const d of o.days) {
    const n = d.unique != null ? `${d.unique} j.` : (d.state === "hors_ligne" ? "hors ligne" : d.state === "vide" ? "0" : "");
    const tip = d.state === "actif" ? `${d.unique} joueur(s), ${dur(d.playMs)}` : STATE_LABEL[d.state];
    cells += `<div class="d lv-${d.level}${d.date === selected ? " sel" : ""}${d.date === today() ? " today" : ""}" data-date="${d.date}" data-state="${d.state}" title="${esc(tip)}"><span class="num">${parseDate(d.date).getUTCDate()}</span><span class="cnt">${esc(n)}</span></div>`;
  }
  const legend = `<div class="legend">
    <span><i class="lv-tres_forte"></i>${lv[3]}+ joueurs</span><span><i class="lv-bonne"></i>${lv[2]}–${lv[3] - 1}</span>
    <span><i class="lv-faible"></i>${lv[1]}–${lv[2] - 1}</span><span><i class="lv-tres_faible"></i>${lv[0]}–${lv[1] - 1}</span>
    <span><i class="lv-vide"></i>serveur en ligne, aucune connexion</span><span><i class="lv-hors_ligne"></i>serveur hors ligne</span></div>`;
  const nav = `<a class="btn" href="#/calendrier/${addMonths(m, -12)}">◀◀</a><a class="btn" href="#/calendrier/${addMonths(m, -1)}">◀</a><span>${monthFr(m)}</span><a class="btn" href="#/calendrier/${addMonths(m, 1)}">▶</a><a class="btn" href="#/calendrier/${addMonths(m, 12)}">▶▶</a>`;
  setTimeout(() => {
    app.querySelectorAll(".cal .d[data-date]").forEach(el => {
      if (el.dataset.state === "futur" || el.dataset.state === "non_suivi") return;
      el.onclick = () => { location.hash = `#/calendrier/${m}/${el.dataset.date}`; };
    });
  });
  let detail = "";
  if (selected) {
    try { detail = await dayBlock(selected); } catch (e) { detail = err(e); }
  }
  return head("Calendrier de fréquentation", nav) + parch(monthFr(m), `<div class="cal">${cells}</div>${legend}`) + detail;
}

async function dayBlock(date) {
  const d = await api("day?date=" + date);
  let body;
  if (d.state === "futur" || d.state === "non_suivi") body = `<p class="muted">${STATE_LABEL[d.state]}.</p>`;
  else if (d.state === "hors_ligne") body = `<p class="muted">Le serveur était hors ligne toute la journée.</p>`;
  else {
    body = `<div class="tiles">
      ${tile("Joueurs uniques", num(d.unique))}
      ${tile("Connexions", num(d.connections))}
      ${tile("Déconnexions", num(d.disconnections))}
      ${tile("Heures jouées", hours(d.playMs))}
      ${tile("Moyenne connectés", dec(d.avgConcurrent, 2))}
      ${tile("Maximum simultané", num(d.maxConcurrent))}
      ${tile("Heure de pointe", hh(d.peakHour))}
      ${tile("Nouveaux joueurs", num(d.newPlayers))}
      ${tile("Retours après absence", num(d.returns))}
      ${tile("Serveur en ligne", dur(d.uptimeMinutes * 60000))}
    </div><h3 style="margin-top:1rem">Joueurs connectés en moyenne, heure par heure</h3>${hoursChart(d.hours)}`;
    if (d.players) body += `<h3>Présents ce jour (staff)</h3><p>${d.players.map(plink).join(", ") || "—"}</p>`;
  }
  return parch(esc(dateFr(date)), body + `<p><a href="#/jour/${date}">Page de la journée</a> · <a href="#/semaine/${date}">Sa semaine</a> · <a href="#/heures/jour/${date}">Heures</a></p>`);
}

async function pageJour(date) {
  const dt = date || today();
  return head("Journée", `<a class="btn" href="#/jour/${addDays(dt, -1)}">◀</a><input type="date" id="pick" value="${dt}"><a class="btn" href="#/jour/${addDays(dt, 1)}">▶</a>`) + await dayBlock(dt);
}

async function pageSemaine(date) {
  const o = await api("week?date=" + (date || today()));
  const nav = `<a class="btn" href="#/semaine/${addDays(o.from, -7)}">◀</a><span>${esc(o.label)}</span><a class="btn" href="#/semaine/${addDays(o.from, 7)}">▶</a>`;
  if (o.noData) return head("Rapport hebdomadaire", nav) + parch("", `<p class="empty">Aucune donnée : le serveur n'a pas été suivi en ligne cette semaine.</p>`) + parch("Fréquentation sur sept jours", dailyChart(o.days));
  const ev = o.evolution;
  const rows = o.days.map(d => `<tr class="click" data-href="#/jour/${d.date}"><td>${esc(dateFr(d.date))}</td><td class="n">${d.unique ?? "—"}</td><td class="n">${d.connections ?? "—"}</td><td class="n">${d.playMs != null ? hours(d.playMs) : "—"}</td><td class="n">${d.maxConcurrent ?? "—"}</td><td>${d.peakHour != null ? hh(d.peakHour) : (STATE_LABEL[d.state] || "—")}</td></tr>`).join("");
  return head("Rapport hebdomadaire", nav) +
    parch("Bilan de la semaine", `<div class="tiles">
      ${tile("Joueurs uniques", num(o.unique), pct(ev.unique))}
      ${tile("Connexions", num(o.connections), pct(ev.connections))}
      ${tile("Temps de jeu cumulé", hours(o.playMs), pct(ev.playMs))}
      ${tile("Moyenne quotidienne", dec(o.avgDailyUnique, 1) + " joueurs", pct(ev.avgDailyUnique))}
      ${tile("Jour le plus fréquenté", o.mostDay ? esc(o.mostDay.weekday) : "—", o.mostDay ? o.mostDay.unique + " joueur(s)" : "")}
      ${tile("Jour le moins fréquenté", o.leastDay ? esc(o.leastDay.weekday) : "—", o.leastDay ? o.leastDay.unique + " joueur(s)" : "")}
      ${tile("Heures de pointe", o.peakHours.length ? o.peakHours.map(hh).join(", ") : "—")}
      ${tile("Record simultané", num(o.recordConcurrent))}
    </div><p class="muted">Les pourcentages comparent avec la semaine précédente (absents si elle n'a pas de données).</p>`) +
    parch("Fréquentation sur sept jours", dailyChart(o.days)) +
    parch("Détail", `<div class="scroll"><table><tr><th>Jour</th><th class="n">Joueurs</th><th class="n">Connexions</th><th class="n">Heures</th><th class="n">Max.</th><th>Pointe</th></tr>${rows}</table></div>`);
}

function dayTable(list) {
  if (!list.length) return `<p class="muted">Aucune journée.</p>`;
  return `<div class="scroll"><table><tr><th>Date</th><th class="n">Joueurs</th><th class="n">Heures</th><th class="n">Max.</th><th>Pointe</th></tr>${list.map(d =>
    `<tr class="click" data-href="#/jour/${d.date}"><td>${esc(dateFr(d.date))}</td><td class="n">${d.unique}</td><td class="n">${hours(d.playMs)}</td><td class="n">${d.maxConcurrent}</td><td>${hh(d.peakHour)}</td></tr>`).join("")}</table></div>`;
}
const dateList = arr => arr.length ? arr.map(d => `<a href="#/jour/${d}">${dateShort(d)}</a>`).join(", ") : `<span class="muted">aucune</span>`;

async function pageMois(ym) {
  const m = ym || thisMonth();
  const o = await api("month?mois=" + m);
  const nav = `<a class="btn" href="#/mois/${addMonths(m, -1)}">◀</a><span>${esc(o.label)}</span><a class="btn" href="#/mois/${addMonths(m, 1)}">▶</a><a class="btn" href="#/comparer/${addMonths(m, -1)}/${m}">Comparer</a>`;
  if (o.noData) return head("Rapport mensuel", nav) + parch("", `<p class="empty">Aucune donnée pour ce mois : le serveur n'a pas été suivi en ligne.</p>`);
  return head("Rapport mensuel", nav) +
    parch("Fréquentation", `<div class="tiles">
      ${tile("Joueurs uniques", num(o.unique))}
      ${tile("Connexions", num(o.connections))}
      ${tile("Heures jouées", hours(o.playMs))}
      ${tile("Moyenne par jour", dec(o.avgDailyUnique, 1) + " joueurs")}
      ${tile("Moyenne simultanée", dec(o.avgConcurrent, 2))}
      ${tile("Record simultané", num(o.recordConcurrent), o.recordDay ? "le " + dateShort(o.recordDay) : "")}
      ${tile("Joueurs actifs", o.activePlayers != null ? num(o.activePlayers) : "—", `au moins ${o.activeMinDays} jours joués`)}
      ${tile("Journées actives", num(o.activeDays))}
      ${tile("Journées sans connexion", num(o.inactiveDays))}
      ${tile("Journées hors ligne", num(o.offlineDays.length))}
    </div>`) +
    parch("Analyse du mois", `<div class="tiles">
      ${tile("Jour le plus fréquenté", esc(o.bestWeekday || "—"))}
      ${tile("Jour le moins fréquenté", esc(o.worstWeekday || "—"))}
      ${tile("Heure de pointe", hh(o.peakHour))}
      ${tile("Joueur le plus actif", o.mostActivePlayer ? plink(o.mostActivePlayer.name) : "—", o.mostActivePlayer ? dur(o.mostActivePlayer.playMs) : "")}
      ${tile("Temps moyen par joueur", dur(o.avgPlayPerPlayer))}
      ${tile("Nouveaux joueurs", num(o.newPlayers))}
      ${tile("Retours après longue absence", num(o.returns))}
    </div><h3 style="margin-top:1rem">Moyenne de joueurs par jour de la semaine</h3>${barChart(o.weekdays.map(w => ({ label: w.day, short: w.day.slice(0, 3), value: w.avg })), { fmt: v => dec(v, 1) + " joueurs" })}`) +
    parch("Joueurs uniques jour par jour", dailyChart(o.days)) +
    `<div class="grid2">` +
    parch("Les 10 journées les plus fréquentées", dayTable(o.topDays)) +
    parch("Les 10 journées les moins fréquentées", dayTable(o.bottomDays)) +
    `</div>` +
    parch("Journées calmes", `<p><b>Peu de connexions</b> (au plus ${num(o.lowDayMax)} joueur(s)) : ${dateList(o.lowDays)}</p>
      <p><b>Aucune connexion</b> (serveur en ligne) : ${dateList(o.emptyDays)}</p>
      <p><b>Serveur hors ligne</b> : ${dateList(o.offlineDays)}</p>`);
}

async function pageComparer(a, b) {
  const B = b || thisMonth(), A = a || addMonths(B, -1);
  const o = await api(`compare?a=${A}&b=${B}`);
  const opts = sel => { let s = ""; let m = thisMonth(); for (let i = 0; i < 36; i++, m = addMonths(m, -1)) s += `<option value="${m}"${m === sel ? " selected" : ""}>${monthFr(m)}</option>`; return s; };
  const row = (label, k, f) => `<tr><td>${label}</td><td class="n">${o.a[k] != null ? f(o.a[k]) : "—"}</td><td class="n">${o.b[k] != null ? f(o.b[k]) : "—"}</td><td class="n">${pct(o.evolution[k])}</td></tr>`;
  setTimeout(() => {
    const go = () => location.hash = `#/comparer/${document.getElementById("ma").value}/${document.getElementById("mb").value}`;
    document.getElementById("ma").onchange = go;
    document.getElementById("mb").onchange = go;
  });
  const warn = (o.a.noData || o.b.noData) ? `<p class="muted">Un des deux mois n'a aucune donnée : les évolutions ne sont pas calculées.</p>` : "";
  return head("Comparer deux mois") + parch("", `<p><select id="ma">${opts(A)}</select> comparé à <select id="mb">${opts(B)}</select></p>${warn}
    <div class="scroll"><table><tr><th></th><th class="n">${monthFr(A)}</th><th class="n">${monthFr(B)}</th><th class="n">Évolution</th></tr>
    ${row("Joueurs uniques", "unique", num)}${row("Connexions", "connections", num)}${row("Temps de jeu", "playMs", hours)}
    ${row("Moyenne quotidienne", "avgDailyUnique", v => dec(v, 1))}${row("Moyenne simultanée", "avgConcurrent", v => dec(v, 2))}
    ${row("Record de fréquentation", "recordConcurrent", num)}${row("Joueurs actifs", "activePlayers", num)}</table></div>`);
}

async function pageAnnee(y) {
  const year = Number(y) || Number(today().slice(0, 4));
  const o = await api("year?annee=" + year);
  const nav = `<a class="btn" href="#/annee/${year - 1}">◀</a><span>${year}</span><a class="btn" href="#/annee/${year + 1}">▶</a>`;
  const series = o.months.map(m => ({ label: m.label, short: m.label.slice(0, 3), value: m.noData ? null : m.unique }));
  const rows = o.months.map(m => `<tr class="click" data-href="#/mois/${m.month}"><td>${esc(m.label)}</td>${m.noData ? `<td colspan="4" class="muted">pas de données</td>` : `<td class="n">${num(m.unique)}</td><td class="n">${num(m.connections)}</td><td class="n">${hours(m.playMs)}</td><td class="n">${num(m.recordConcurrent)}</td>`}</tr>`).join("");
  if (o.noData) return head("Archives annuelles", nav) + parch("", `<p class="empty">Aucune donnée pour ${year}.</p>`);
  return head("Archives annuelles", nav) +
    parch("Bilan de l'année " + year, `<div class="tiles">
      ${tile("Joueurs uniques", num(o.unique))}
      ${tile("Connexions", num(o.connections))}
      ${tile("Temps de jeu total", hours(o.playMs))}
      ${tile("Mois le plus actif", esc(o.bestMonth.label), o.bestMonth.unique + " joueurs")}
      ${tile("Mois le moins actif", esc(o.worstMonth.label), o.worstMonth.unique + " joueurs")}
      ${tile("Journée record", o.recordDay ? dateShort(o.recordDay.date) : "—", o.recordDay ? o.recordDay.unique + " joueurs" : "")}
      ${tile("Record simultané", num(o.recordConcurrent), o.recordConcurrentDay ? "le " + dateShort(o.recordConcurrentDay) : "")}
    </div>`) +
    parch("Évolution de la fréquentation (joueurs uniques par mois)", lineChart(series, { fmt: v => num(v) + " joueurs" })) +
    parch("Mois par mois", `<div class="scroll"><table><tr><th>Mois</th><th class="n">Joueurs</th><th class="n">Connexions</th><th class="n">Heures</th><th class="n">Record</th></tr>${rows}</table></div>`);
}

async function pageHeures(period, date) {
  const p = ["jour", "semaine", "mois"].includes(period) ? period : "mois";
  const d = date || today();
  const o = await api(`hours?periode=${p}&date=${d}`);
  const step = p === "jour" ? 1 : p === "semaine" ? 7 : null;
  const prev = step ? addDays(o.from, -step) : addMonths(o.from.slice(0, 7), -1) + "-01";
  const next = step ? addDays(o.from, step) : addMonths(o.from.slice(0, 7), 1) + "-01";
  const tabs = ["jour", "semaine", "mois"].map(x => `<a class="btn${x === p ? " chip on" : ""}" href="#/heures/${x}/${d}">${x}</a>`).join("");
  const nav = tabs + `<a class="btn" href="#/heures/${p}/${prev}">◀</a><span>${esc(o.label)}</span><a class="btn" href="#/heures/${p}/${next}">▶</a>`;
  if (!o.daysWithData) return head("Heures de pointe", nav) + parch("", `<p class="empty">Aucune donnée sur cette période.</p>`);
  return head("Heures de pointe", nav) +
    parch("Analyse", `<div class="tiles">
      ${tile("Heure la plus fréquentée", hh(o.mostHour))}
      ${tile("Heure la moins fréquentée", hh(o.leastHour))}
      ${tile("Moyenne de joueurs par heure", dec(o.avgPerHour, 2))}
      ${tile("Forte activité", o.highHours.length ? o.highHours.map(hh).join(", ") : "—")}
      ${tile("Faible activité", o.lowHours.length ? o.lowHours.map(hh).join(", ") : "—")}
      ${tile("Jours analysés", num(o.daysWithData))}
    </div>`) +
    parch("Joueurs connectés en moyenne, sur 24 heures", hoursChart(o.hours)) +
    parch("Connexions par tranche horaire", hoursChart(o.hours, "connections", v => num(v) + " connexion(s)"));
}

function profileBlocks(p) {
  const c = p.combat, b = p.construction, x = p.exploration;
  let html = parch("Combat", `<div class="tiles">
      ${tile("Joueurs vaincus", num(c.playerKills))}${tile("Morts", num(c.deaths))}
      ${tile("Ratio éliminations / morts", c.ratio != null ? dec(c.ratio, 2) : "—")}
      ${tile("Monstres tués", num(c.mobKills))}${tile("Boss vaincus", num(c.bossKills))}
      ${tile("Victoires en combat", num(c.victories), "joueurs + boss vaincus")}
      ${tile("Dégâts infligés", hearts(c.damageDealt))}${tile("Dégâts reçus", hearts(c.damageTaken))}
    </div>`) +
    parch("Construction et récolte", `<div class="tiles">
      ${tile("Blocs minés", num(b.mined))}${tile("Blocs posés", num(b.placed))}${tile("Objets fabriqués", num(b.crafted))}
      ${tile("Objets ramassés", num(b.pickedUp))}${tile("Objets utilisés", num(b.used))}
    </div>`) +
    parch("Exploration", `<div class="tiles">
      ${tile("Distance totale", km(x.totalCm))}${tile("À pied", km(x.walkCm))}${tile("À cheval", km(x.horseCm))}
      ${tile("En bateau", km(x.boatCm))}${tile("En vol", km(x.flyCm), "créatif et élytres")}${tile("À la nage", km(x.swimCm))}
      ${tile("Sauts", num(x.jumps))}${tile("Dimensions visitées", num(x.dimensionsVisited))}
    </div>${x.dimensions && x.dimensions.length ? `<h3 style="margin-top:1rem">Temps passé par dimension</h3><table>${x.dimensions.map(d => `<tr><td>${esc(dimName(d.id))}</td><td class="n">${dur(d.ms)}</td></tr>`).join("")}</table>` : ""}`);
  if (p.extra) html += p.extra.map(s => parch(esc(s.title), `<dl class="kv">${Object.entries(s.values).map(([k, v]) => `<dt>${esc(k)}</dt><dd>${esc(v)}</dd>`).join("")}</dl>`)).join("");
  if (!p.hasVanilla) html = `<p class="note">Les statistiques Minecraft de ce joueur ne sont pas encore disponibles (elles apparaissent après sa prochaine sauvegarde).</p>` + html;
  return html;
}
function dimName(id) {
  return ({ "minecraft:overworld": "Surface", "minecraft:the_nether": "Nether", "minecraft:the_end": "End" })[id] || id;
}

async function pageJoueur(name) {
  let names = [];
  try { names = await api("names"); } catch (e) { /* sans liste */ }
  const search = `<input list="noms" id="q" placeholder="Rechercher un joueur" value="${esc(name || "")}"><datalist id="noms">${names.map(n => `<option value="${esc(n)}">`).join("")}</datalist><button id="go">Voir</button>`;
  setTimeout(() => {
    const go = () => { const v = document.getElementById("q").value.trim(); if (v) location.hash = "#/joueur/" + encodeURIComponent(v); };
    document.getElementById("go").onclick = go;
    document.getElementById("q").onkeydown = e => { if (e.key === "Enter") go(); };
  });
  if (!name) return head("Registre des joueurs", search) + parch("", `<p class="muted">Choisis un joueur pour voir ses statistiques publiques. Les connexions et absences restent privées.</p>`);
  const p = await api("player?nom=" + encodeURIComponent(name));
  return head("Registre de " + esc(p.name), search) + parch("Temps de jeu", `<div class="tiles">${tile("Temps de jeu total", dur(p.playMs))}</div>`) + profileBlocks(p);
}

function privateBlocks(p, staff) {
  const a = p.activity;
  const absent = p.online ? "connecté en ce moment" : a.msSinceLast < 0 ? "jamais vu depuis l'installation" : dur(a.msSinceLast);
  let html = parch("Informations générales", `<div class="tiles">
      ${tile("Statut", badge(a.status, a.statusCss))}
      ${tile("Première connexion", p.firstSeen ? when(p.firstSeen) : (p.preexisting ? "avant le registre" : "—"), p.firstSeenEstimated ? "première trace dans les fichiers Minecraft" : "")}
      ${tile("Dernière connexion", p.online ? "en jeu" : p.lastSeenEstimated ? when(p.lastSeen) : when(p.lastLogin), p.lastSeenEstimated ? "retrouvée dans les fichiers Minecraft" : "")}
      ${tile("Connexions", num(p.connections), "depuis l'installation")}
      ${tile("Temps de jeu total", dur(p.playMs))}
      ${tile("7 derniers jours", dur(a.play7))}
      ${tile("30 derniers jours", dur(a.play30))}
      ${tile("Jours actifs", num(a.activeDaysTotal), "depuis l'installation")}
      ${tile("Jours sans connexion", num(a.daysWithoutConnection), "depuis l'installation")}
      ${p.online ? tile("Session en cours", dur(p.sessionMs)) : ""}
    </div>${staff ? `<p class="muted">UUID : ${esc(p.uuid)} · entrée créée par : ${esc(p.source)}${p.whitelisted === false ? " · <b>n'est plus dans la whitelist</b>" : ""}</p>${discordActions(p.discordId, p.name, null, p.discordName)}` : ""}`) +
    parch("Présence et absences", `<div class="tiles">
      ${tile("Dernière activité", p.online ? "maintenant" : when(p.lastSeen))}
      ${tile("Temps écoulé", absent)}
      ${tile("Heures d'absence", a.hoursAbsent >= 0 ? num(a.hoursAbsent) : "—")}
      ${tile("Jours d'absence", a.daysSinceLast >= 0 ? num(a.daysSinceLast) : "—")}
      ${tile("Jours consécutifs sans connexion", a.daysSinceLast >= 0 ? num(a.daysSinceLast) : "—")}
      ${tile("Jours actifs sur 7 jours", num(a.activeDays7))}
      ${tile("Jours actifs sur 30 jours", num(a.activeDays30), a.window30 < 30 ? `sur ${a.window30} jours suivis` : "")}
      ${tile("Jours inactifs sur 30 jours", num(a.inactiveDays30))}
      ${tile("Moyenne par semaine", dec(a.avgHoursPerWeek, 1) + " h")}
      ${tile("Moyenne par mois", dec(a.avgHoursPerMonth, 1) + " h")}
    </div>`) +
    parch("Temps de jeu des 30 derniers jours", barChart(p.last30.map(d => ({ label: dateFr(d.date), short: dateShort(d.date), value: d.tracked ? d.ms / 3600000 : null, none: "avant le suivi" })), { fmt: v => dec(v, 1) + " h", fmtAxis: v => dec(v, 1) + "h" }));
  if (p.sessions) {
    const rows = p.sessions.map(s => `<tr><td>${when(s.start)}</td><td>${s.end ? when(s.end) : "—"}</td><td class="n">${dur(s.duration)}</td><td>${esc(s.reason)}</td></tr>`).join("");
    html += parch("Historique des connexions", rows ? `<div class="scroll"><table><tr><th>Connexion</th><th>Déconnexion</th><th class="n">Durée</th><th>Fin</th></tr>${rows}</table></div>` : `<p class="muted">Aucune session enregistrée.</p>`);
  }
  return html + profileBlocks(p);
}

async function pageMoi() {
  try {
    const p = await api("me");
    return head("Mon registre – " + esc(p.name)) + `<p class="note">Cette page est privée : elle n'est visible qu'avec ton lien personnel (commande /stats). Pour changer de lien : /stats nouveaulien.</p>` + privateBlocks(p, false);
  } catch (e) {
    return head("Mon registre") + parch("", `<p>Pour consulter ton registre personnel, tape <b>/stats</b> en jeu puis clique sur le lien reçu.</p>`);
  }
}

let staffFilter = "";
let contactQuery = "";
let contactOnlyDiscord = false;
let contactShowDone = true;

function discordActions(id, name, message, dname) {
  if (!id) return `<div class="nodiscord">Aucun compte Discord lié (ni whitelist Discord, ni /pseudo).</div>`;
  return `${dname ? `<div class="meta">Discord : <b>${esc(dname)}</b></div>` : ""}<div class="acts">
    <a class="btn small discord" href="https://discord.com/users/${esc(id)}" target="_blank" rel="noopener">Profil Discord</a>
    <button class="small ghost" data-copy="<@${esc(id)}>" data-what="Mention">Copier la mention</button>
    <button class="small ghost" data-copy="${esc(id)}" data-what="Identifiant">Copier l'ID</button>
    ${message ? `<button class="small ghost" data-copy="${esc(message)}" data-what="Message">Copier le message</button>` : ""}
  </div>`;
}

function bindCopy() {
  app.querySelectorAll("[data-copy]").forEach(b => b.onclick = ev => { ev.stopPropagation(); copyText(b.dataset.copy, b.dataset.what); });
  app.querySelectorAll("[data-absence]").forEach(b => b.onclick = async ev => {
    ev.stopPropagation();
    const close = b.dataset.action === "fermer";
    const name = b.dataset.absence;
    if (!confirm(close ? `Fermer (supprimer) le ticket d'absence de ${name} sur Discord ?`
      : `Ouvrir un ticket « absence non justifiée » pour ${name} sur Discord ?\nUn salon privé sera créé avec le joueur dans la catégorie des absences.`)) return;
    b.disabled = true;
    try {
      const r = await api("staff/absence", { method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name, discordId: b.dataset.discord || null, action: close ? "fermer" : "ouvrir" }) });
      toast(r.message);
      await route();
    } catch (e) { toast(e.message); b.disabled = false; }
  });
  app.querySelectorAll("a[data-stop]").forEach(a => a.onclick = ev => ev.stopPropagation());
  bindJustify();
}

/* Date saisie en JJ/MM/AAAA → AAAA-MM-JJ ; "" si vide ; null si annulé ou invalide. */
function askDate(message, current) {
  const cur = current ? current.split("-").reverse().join("/") : "";
  const v = prompt(message + "\n(JJ/MM/AAAA, laisser vide si inconnue)", cur);
  if (v === null) return null;
  const t = v.trim();
  if (!t) return "";
  const m = t.match(/^(\d{1,2})[\/.-](\d{1,2})[\/.-](\d{4})$/);
  if (!m) { toast("Date invalide : utilise JJ/MM/AAAA"); return null; }
  return `${m[3]}-${m[2].padStart(2, "0")}-${m[1].padStart(2, "0")}`;
}
const dateFrIso = iso => iso ? iso.split("-").reverse().join("/") : "";

async function justifyAction(action, name, discordId, extra = {}) {
  try {
    const r = await api("staff/justify", { method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify(Object.assign({ action, name, discordId }, extra)) });
    toast(r.message);
    await route();
  } catch (e) { toast(e.message); }
}

function bindJustify() {
  app.querySelectorAll("[data-justify]").forEach(b => b.onclick = async ev => {
    ev.stopPropagation();
    const name = b.dataset.justify, id = b.dataset.discord || null, action = b.dataset.action;
    if (action === "donner") {
      const date = askDate(`Absence justifiée pour ${name}.\nLe grade Absent lui sera donné sur Discord et il ne pourra plus se connecter jusqu'à son retour.\nDate de retour prévue ?`, "");
      if (date === null) return;
      const reason = prompt("Motif (facultatif) :", "") ?? "";
      justifyAction("donner", name, id, { returnDate: date, reason });
    } else if (action === "verifie") {
      const date = askDate(`Absence de ${name} vérifiée.\nNouvelle date de retour prévue ?`, b.dataset.date || "");
      if (date === null) return;
      justifyAction("verifie", name, id, { returnDate: date });
    } else if (confirm(`Retirer l'absence justifiée de ${name} ? Le grade Absent sera retiré sur Discord.`)) {
      justifyAction("retirer", name, id);
    }
  });
}

function justifyBtn(m) {
  if (!m.discordId) return "";
  if (m.justified) return `<span class="badge justifie">🕊 Justifiée${m.returnDate ? " · retour " + dateFrIso(m.returnDate) : ""}</span>${m.needsCheck ? ` <span class="badge inactif">À vérifier</span>` : ""}`;
  return `<button class="small ghost" data-justify="${esc(m.name)}" data-discord="${esc(m.discordId)}" data-action="donner">🕊 Justifiée</button>`;
}

/* Bouton « Absence » : ouvre un ticket Discord avec le joueur, ou mène au ticket déjà ouvert. */
function absenceBtn(m) {
  if (!m.discordId) return `<span class="muted">pas de Discord</span>`;
  if (m.ticketUrl) return `<a class="btn small discord" data-stop href="${esc(m.ticketUrl)}" target="_blank" rel="noopener">🎫 Ticket ouvert</a> <button class="small ghost" data-absence="${esc(m.name)}" data-discord="${esc(m.discordId)}" data-action="fermer">Fermer</button>`;
  return `<button class="small absence" data-absence="${esc(m.name)}" data-discord="${esc(m.discordId)}">⚑ Absence</button>`;
}

async function pageStaff(sub, arg) {
  if (SESSION.level !== "staff") return pageConnexion();
  if (sub === "joueur" && arg) {
    const p = await api("staff/player?uuid=" + encodeURIComponent(arg));
    setTimeout(bindCopy);
    return head("Registre de " + esc(p.name), `<a class="btn" href="#/staff/absences">◀ Retour</a>`) + privateBlocks(p, true);
  }
  const tab = sub === "absences" ? "absences" : sub === "factions" ? "factions" : "contacter";
  const tabs = `<div class="tabs"><a class="btn${tab === "contacter" ? " on" : ""}" href="#/staff">☎ À contacter</a><a class="btn${tab === "factions" ? " on" : ""}" href="#/staff/factions">⚔ Factions</a><a class="btn${tab === "absences" ? " on" : ""}" href="#/staff/absences">☾ Toutes les absences</a></div>`;
  const body = tab === "absences" ? await staffAbsences() : tab === "factions" ? await staffFactions(arg) : await staffContacts();
  return head("Espace du staff") + tabs + body;
}

async function staffContacts() {
  const o = await api("staff/contacts");
  const all = o.players;
  const todo = all.filter(p => !p.contactedAt);
  const never = all.filter(p => p.never).length;
  let list = all.filter(p => (contactShowDone || !p.contactedAt) && (!contactOnlyDiscord || p.discordId)
    && (!contactQuery || p.name.toLowerCase().includes(contactQuery.toLowerCase())));
  const cards = list.map(p => {
    const days = p.days >= 0 ? `${p.days}<small> j</small>` : "?";
    const last = p.never ? (p.addedAt ? `Jamais connecté · whitelisté le ${when(p.addedAt)}` : "Jamais connecté")
      : `Dernière connexion : ${when(p.lastSeen)}${p.lastSeenEstimated ? " (retrouvée)" : ""}`;
    const done = p.contactedAt ? `<span class="badge done">Contacté le ${when(p.contactedAt)}</span>` : "";
    return `<div class="card${p.contactedAt ? " done" : ""}">
      <div class="top"><span class="name">${p.uuid ? `<a href="#/staff/joueur/${esc(p.uuid)}">${esc(p.name)}</a>` : esc(p.name)}</span><span class="days">${days}</span></div>
      <div>${badge(p.status, p.statusCss)} ${done}</div>
      <div class="meta">${last}<br>Temps de jeu total : ${dur(p.playMs)} · ${p.activeDays30} jour(s) joués sur 30</div>
      ${p.discordId ? `<div class="msg">${esc(p.message)}</div>` : ""}
      ${discordActions(p.discordId, p.name, p.message, p.discordName)}
      ${p.discordId ? `<div class="acts">${absenceBtn(p)} ${justifyBtn(p)}</div>` : ""}
      <div class="acts">${p.contactedAt
        ? `<button class="small ghost" data-contact="${esc(p.key)}" data-done="0">Annuler « contacté »</button>`
        : `<button class="small ok" data-contact="${esc(p.key)}" data-done="1">✔ Marquer comme contacté</button>`}</div>
    </div>`;
  }).join("");
  setTimeout(() => {
    bindCopy();
    app.querySelectorAll("[data-contact]").forEach(b => b.onclick = async () => {
      b.disabled = true;
      try {
        await api("staff/contact", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ key: b.dataset.contact, done: b.dataset.done === "1" }) });
        toast(b.dataset.done === "1" ? "Marqué comme contacté" : "Contact annulé");
        route();
      } catch (e) { toast(e.message); b.disabled = false; }
    });
    const q = document.getElementById("cq");
    q.oninput = () => { contactQuery = q.value; clearTimeout(q.t); q.t = setTimeout(() => { route().then(() => { const n = document.getElementById("cq"); n.focus(); n.setSelectionRange(n.value.length, n.value.length); }); }, 300); };
    document.getElementById("cd").onchange = e => { contactOnlyDiscord = e.target.checked; route(); };
    document.getElementById("cs").onchange = e => { contactShowDone = e.target.checked; route(); };
  });
  const filterNote = o.filtering ? `Whitelist suivie : <b>${esc(o.whitelistSource)}</b>. Les joueurs retirés de la whitelist n'apparaissent plus.`
    : `Aucune whitelist active : tous les joueurs connus sont listés.`;
  const just = o.justified || [];
  const toCheck = just.filter(j => j.needsCheck).length;
  const jrows = just.map(j => `<tr class="${j.uuid ? "click" : ""}"${j.uuid ? ` data-href="#/staff/joueur/${esc(j.uuid)}"` : ""}>
      <td><b>${esc(j.name)}</b>${j.source === "discord" ? `<br><span class="muted">grade donné sur Discord</span>` : ""}</td>
      <td>${j.discordName ? esc(j.discordName) : `<span class="muted">${esc(j.discordId)}</span>`}</td>
      <td>${when(j.since)}<br><span class="muted">il y a ${j.days} j</span></td>
      <td>${j.returnDate ? dateFrIso(j.returnDate) : `<span class="muted">inconnue</span>`}</td>
      <td>${j.reason ? esc(j.reason) : `<span class="muted">—</span>`}</td>
      <td>${j.needsCheck ? `<span class="badge inactif">À vérifier</span>` : `<span class="badge justifie">OK</span>`}</td>
      <td><button class="small ok" data-justify="${esc(j.name)}" data-discord="${esc(j.discordId)}" data-action="verifie" data-date="${esc(j.returnDate || "")}">✔ Vérifié</button>
          <button class="small ghost" data-justify="${esc(j.name)}" data-discord="${esc(j.discordId)}" data-action="retirer">Retirer</button></td></tr>`).join("");
  const tk = o.tickets || [];
  const trows = tk.map(t => `<tr class="${t.uuid ? "click" : ""}"${t.uuid ? ` data-href="#/staff/joueur/${esc(t.uuid)}"` : ""}>
      <td><b>${esc(t.name)}</b></td><td>${t.discordName ? esc(t.discordName) : "—"}</td>
      <td class="n">${t.days >= 0 ? t.days + " j" : "—"}</td><td>${when(t.ticketAt)}</td>
      <td>${absenceBtn(t)} ${justifyBtn(t)}</td></tr>`).join("");
  const ticketBlock = tk.length ? parch(`🎫 Tickets d'absence ouverts (${tk.length})`, `<p class="muted">Un ticket est déjà ouvert avec ces joueurs sur Discord : ils ne sont plus proposés à contacter. Ferme le ticket une fois la raison connue (ou passe le joueur en absence justifiée).</p>
      <div class="scroll"><table><thead><tr><th>Joueur</th><th>Discord</th><th class="n">Absent depuis</th><th>Ticket ouvert le</th><th></th></tr></thead><tbody>${trows}</tbody></table></div>`) : "";
  const justBlock = parch(`🕊 Absences justifiées (${just.length})`, just.length
    ? `<p class="muted">Ces joueurs ont le grade Absent sur Discord : ils ne sont pas proposés « à contacter » et ne peuvent pas se connecter. Ils retirent eux-mêmes leur absence dans le salon de retour en cliquant sur ✅. Au bout de ${o.checkDays} jours (ou après la date de retour prévue), le panel demande de vérifier la date de retour.</p>
       <div class="scroll"><table><thead><tr><th>Joueur</th><th>Discord</th><th>Depuis</th><th>Retour prévu</th><th>Motif</th><th>Suivi</th><th></th></tr></thead><tbody>${jrows}</tbody></table></div>`
    : `<p class="muted">Aucune absence justifiée. Utilise le bouton « 🕊 Justifiée » sur un joueur, ou donne-lui le grade Absent sur Discord.</p>`);
  return `<div class="hero">
      ${kpi("☎", "À contacter", num(todo.length), `absents depuis ${o.threshold} jours ou plus`, todo.length ? "alert" : "")}
      ${kpi("🕊", "Absences justifiées", num(just.length), toCheck ? `${toCheck} à vérifier` : "aucune à vérifier", toCheck ? "alert" : "")}
      ${kpi("🎫", "Tickets ouverts", num(tk.length))}
      ${kpi("✔", "Déjà contactés", num(o.contacted))}
      ${kpi("☁", "Avec un compte Discord", num(o.withDiscord), `sur ${num(all.length)} joueurs listés`)}
      ${kpi("✚", "Jamais connectés", num(never), "whitelistés mais jamais venus")}
    </div>
    ${ticketBlock}
    ${justBlock}
    <p class="note">${filterNote} Ces propositions sont informatives : rien n'est envoyé automatiquement. « Contacté » disparaît dès que le joueur revient.</p>` +
    parch("Joueurs inactifs à contacter", `<div class="chips">
        <input id="cq" class="search" placeholder="Rechercher un pseudo" value="${esc(contactQuery)}">
        <label><input type="checkbox" id="cd"${contactOnlyDiscord ? " checked" : ""}> avec Discord seulement</label>
        <label><input type="checkbox" id="cs"${contactShowDone ? " checked" : ""}> afficher les déjà contactés</label>
      </div>${cards ? `<div class="cards">${cards}</div>` : `<p class="empty" style="color:var(--ink-soft)">Personne à contacter : tous les joueurs whitelistés sont venus ces ${o.threshold} derniers jours.</p>`}`);
}

let factionInactiveOnly = false;
async function staffFactions(selected) {
  const o = await api("staff/factions");
  if (!o.groups.length) return parch("", `<p class="empty" style="color:var(--ink-soft)">Aucune faction ni aucun groupe.</p>`);
  const sel = o.groups.find(g => g.name === selected) || o.groups[0];
  const chooser = `<div class="chips">${o.groups.map(g => `<a class="btn small${g === sel ? " on" : ""}" href="#/staff/factions/${encodeURIComponent(g.name)}">${g.kind === "faction" ? "⚔" : "✹"} ${esc(g.name)} <span class="muted" style="color:inherit">(${g.count}${g.inactive ? ` · ${g.inactive} inactif${g.inactive > 1 ? "s" : ""}` : ""})</span></a>`).join("")}</div>`;
  const rows = sel.members.filter(m => !factionInactiveOnly || m.inactive).map(m => `<tr class="${m.uuid ? "click" : ""}"${m.uuid ? ` data-href="#/staff/joueur/${m.uuid}"` : ""}>
      <td><b>${esc(m.name)}</b>${m.accounts ? `<br><span class="muted">${esc(m.accounts)}</span>` : ""}${m.noMinecraft ? `<br><span class="muted">aucun pseudo Minecraft lié</span>` : ""}</td>
      ${sel.kind === "faction" ? `<td>${esc(m.grade || "—")}</td>` : ""}
      <td>${m.discordId ? `<button class="small ghost" data-copy="<@${esc(m.discordId)}>" data-what="Mention">@ ${esc(m.discordName || "Discord")}</button>` : `<span class="muted">—</span>`}</td>
      <td>${badge(m.status, m.statusCss)}</td>
      <td class="n">${m.online ? "—" : m.days >= 0 ? `<b${m.inactive ? ' style="color:var(--blood)"' : ""}>${m.days} j</b>` : "—"}</td>
      <td>${m.justified ? justifyBtn(m) : m.inactive || m.ticketUrl ? absenceBtn(m) + " " + justifyBtn(m) : ""}</td>
      <td>${m.online ? "en jeu" : when(m.lastSeen)}${m.lastSeenEstimated ? ` <span class="muted">*</span>` : ""}</td>
      <td class="n">${m.activeDays7 ?? "—"}</td><td class="n">${m.activeDays30 ?? "—"}</td>
      <td class="n">${m.play30 != null ? dur(m.play30) : "—"}</td><td class="n">${m.avgHoursPerWeek != null ? dec(m.avgHoursPerWeek, 1) + " h" : "—"}</td>
      <td class="n">${m.playMs != null ? dur(m.playMs) : "—"}</td>
      ${sel.kind === "manuel" ? `<td><button class="small ghost" data-remove="${esc(m.key)}" data-name="${esc(m.name)}">Retirer</button></td>` : ""}
    </tr>`).join("");
  const addForm = sel.kind === "manuel" ? `<form id="gadd" class="chips"><input id="gval" class="search" placeholder="Pseudo Discord (ou pseudo Minecraft)" autocomplete="off"><button class="ok">✚ Ajouter à ${esc(sel.name)}</button><span id="gmsg" class="muted"></span></form>
      ${o.discordMembers ? `<p class="muted">${o.discordMembers} membres Discord ${o.discordPartial ? "vérifiés un par un (active « Server Members Intent » sur le bot pour la liste complète)" : "connus"} — mise à jour toutes les 5 minutes. On peut aussi coller une mention ou un identifiant Discord.</p>` : `<p class="muted">Liste des membres Discord indisponible${o.discordError ? " (" + esc(o.discordError) + ")" : ""} : ajoute les joueurs par leur pseudo Minecraft en attendant.</p>`}` : "";
  setTimeout(() => {
    bindCopy();
    const cb = document.getElementById("finact");
    cb.onchange = () => { factionInactiveOnly = cb.checked; route(); };
    app.querySelectorAll("[data-remove]").forEach(b => b.onclick = async ev => {
      ev.stopPropagation();
      if (!confirm(`Retirer ${b.dataset.name} de ${sel.name} ?`)) return;
      try { const r = await api("staff/group", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ group: sel.name, action: "retirer", value: b.dataset.remove }) }); toast(r.message); route(); }
      catch (e) { toast(e.message); }
    });
    const f = document.getElementById("gadd");
    if (f) f.onsubmit = async ev => {
      ev.preventDefault();
      const v = document.getElementById("gval").value.trim();
      if (!v) return;
      try { const r = await api("staff/group", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ group: sel.name, action: "ajouter", value: v }) }); toast(r.message); await route(); }
      catch (e) { document.getElementById("gmsg").textContent = e.message; }
    };
  });
  const head2 = sel.kind === "faction" ? "Membres ajoutés automatiquement depuis Citizen Factions" : "Membres ajoutés par le responsable";
  return chooser + `<div class="hero">
      ${kpi(sel.kind === "faction" ? "⚔" : "✹", sel.name, num(sel.count), sel.kind === "faction" ? "membres de la faction" : "membres suivis")}
      ${kpi("☼", "Actifs", num(sel.active))}
      ${kpi("☾", "Inactifs", num(sel.inactive), `absents depuis ${o.threshold} jours ou plus`, sel.inactive ? "alert" : "")}
      ${kpi("●", "En jeu", num(sel.online))}
    </div>` + parch(esc(head2), `${addForm}<div class="chips"><label><input type="checkbox" id="finact"${factionInactiveOnly ? " checked" : ""}> inactifs seulement (${o.threshold} j et plus)</label></div>
      ${rows ? `<div class="scroll"><table><thead><tr><th>Joueur</th>${sel.kind === "faction" ? "<th>Grade</th>" : ""}<th>Discord</th><th>Statut</th><th class="n">Absent depuis</th><th>Absence</th><th>Dernière connexion</th><th class="n">Actifs 7 j</th><th class="n">Actifs 30 j</th><th class="n">Temps 30 j</th><th class="n">Moy./sem.</th><th class="n">Temps total</th>${sel.kind === "manuel" ? "<th></th>" : ""}</tr></thead><tbody>${rows}</tbody></table></div>`
        : `<p class="muted">${sel.count ? "Aucun membre inactif." : sel.kind === "manuel" ? "Aucun membre : ajoute-les avec leur pseudo Discord." : "Aucun membre dans cette faction."}</p>`}
      <p class="muted">Clique sur un joueur pour voir toutes ses données (sessions, absences, statistiques). * = dernière connexion retrouvée dans les fichiers Minecraft.</p>`);
}

async function staffAbsences() {
  const o = await api("staff/absences");
  const chips = Object.entries(o.counts).map(([k, v]) => `<span class="chip badge ${cssOf(k)}${staffFilter === k ? " on" : ""}" data-f="${esc(k)}">${esc(k)} : ${v}</span>`).join("");
  const list = o.players.filter(p => !staffFilter || p.status === staffFilter);
  list.sort((x, y) => (x.online === y.online ? 0 : x.online ? -1 : 1) || (x.msSinceLast < 0) - (y.msSinceLast < 0) || x.msSinceLast - y.msSinceLast);
  const rows = list.map(p => `<tr class="${p.uuid ? "click" : ""}"${p.uuid ? ` data-href="#/staff/joueur/${p.uuid}"` : ""}><td>${esc(p.name)}</td><td>${badge(p.status, p.statusCss)}</td>
    <td>${p.online ? "en jeu" : when(p.lastSeen)}${p.lastSeenEstimated ? ` <span class="muted" title="retrouvée dans les fichiers Minecraft">*</span>` : ""}</td><td class="n">${p.online ? "—" : p.msSinceLast >= 0 ? dur(p.msSinceLast) : "—"}</td>
    <td class="n">${p.daysSinceLast >= 0 ? p.daysSinceLast : "—"}</td><td class="n">${p.activeDays7}</td><td class="n">${p.activeDays30}</td><td class="n">${p.inactiveDays30}</td>
    <td class="n">${dec(p.avgHoursPerWeek, 1)} h</td><td class="n">${dec(p.avgHoursPerMonth, 1)} h</td>
    <td>${p.discordId ? `<button class="small ghost" data-copy="<@${esc(p.discordId)}>" data-what="Mention">@ ${esc(p.discordName || "Discord")}</button>` : `<span class="muted">—</span>`}</td>
    <td>${p.justified ? justifyBtn(p) : p.daysSinceLast >= 7 || p.ticketUrl ? absenceBtn(p) + " " + justifyBtn(p) : ""}</td></tr>`).join("");
  setTimeout(() => {
    bindCopy();
    app.querySelectorAll(".chip[data-f]").forEach(c => c.onclick = () => { staffFilter = staffFilter === c.dataset.f ? "" : c.dataset.f; route(); });
  });
  const gone = o.leftDiscord || [];
  const goneRows = gone.map(g => `<tr class="click" data-href="#/staff/joueur/${esc(g.uuid)}"><td><b>${esc(g.name)}</b></td><td><span class="muted">${esc(g.discordId)}</span></td><td>${g.online ? "en jeu" : when(g.lastSeen)}</td></tr>`).join("");
  const goneBlock = parch(`🚪 Ont quitté le Discord (${gone.length})`, !o.discordLoaded
    ? `<p class="muted">Liste des membres Discord pas encore chargée : la détection reprendra à la prochaine lecture (toutes les 5 minutes).</p>`
    : gone.length ? `<p class="muted">Ces joueurs sont encore dans la whitelist Minecraft, mais leur compte Discord n'est plus sur le serveur Discord. Ils sont retirés des listes (à contacter, factions, mancies, classements) et réapparaissent automatiquement s'ils reviennent sur le Discord.</p>
      <div class="scroll"><table><thead><tr><th>Joueur</th><th>Compte Discord</th><th>Dernière activité</th></tr></thead><tbody>${goneRows}</tbody></table></div>`
    : `<p class="muted">Aucun joueur whitelisté n'a quitté le Discord.</p>`);
  return `<p class="note">Statuts calculés automatiquement, à titre informatif : aucune sanction n'est appliquée. Whitelist suivie : ${esc(o.whitelistSource)} ; les joueurs qui n'y sont plus sont retirés de la liste. * = dernière connexion retrouvée dans les fichiers Minecraft.</p>` +
    parch("Joueurs de la whitelist", `<div class="chips">${chips}</div><div class="scroll"><table><thead><tr><th>Joueur</th><th>Statut</th><th>Dernière activité</th><th class="n">Écoulé</th><th class="n">Jours abs.</th><th class="n">Actifs 7 j</th><th class="n">Actifs 30 j</th><th class="n">Inactifs 30 j</th><th class="n">Moy./sem.</th><th class="n">Moy./mois</th><th>Discord</th><th>Absence</th></tr></thead><tbody>${rows}</tbody></table></div>`) + goneBlock;
}
function cssOf(label) {
  return ({ "Actif": "actif", "Peu actif": "peu", "Absent depuis plusieurs jours": "absent", "Inactif": "inactif", "Absent justifié": "justifie" })[label] || "jamais";
}

function pageConnexion(expired) {
  setTimeout(() => {
    const f = document.getElementById("loginf");
    if (!f) return;
    f.onsubmit = async ev => {
      ev.preventDefault();
      const msg = document.getElementById("msg");
      try {
        await api("login", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ password: document.getElementById("pw").value }) });
        await loadSession();
        location.hash = "#/staff";
        route();
      } catch (e) { msg.textContent = e.message; }
    };
  });
  return parch("Espace du staff", `<div class="login">${expired ? `<p class="muted">Ce lien a expiré : tape à nouveau /stats admin en jeu.</p>` : ""}
    <p>Connecte-toi avec le mot de passe du staff, ou tape <b>/stats admin</b> en jeu pour recevoir un lien direct.</p>
    <form id="loginf"><input type="password" id="pw" placeholder="Mot de passe" autocomplete="current-password"><button>Entrer</button></form><p id="msg" class="muted"></p></div>`, "login");
}

/* ====================================================================== routeur */

async function route() {
  const raw = location.hash.replace(/^#\/?/, "");
  const [pathPart, queryPart] = raw.split("?");
  const parts = pathPart.split("/").filter(Boolean).map(decodeURIComponent);
  const r = parts[0] || "serveur";
  document.querySelectorAll("nav a").forEach(a => a.classList.toggle("on", a.dataset.r === r || (r === "jour" && a.dataset.r === "calendrier")));
  document.getElementById("side").classList.remove("open");
  const active = document.querySelector("nav a.on");
  document.getElementById("crumb").textContent = active ? active.textContent.trim() : "Registre de Citizen";
  app.innerHTML = `<div class="loading">Consultation des archives…</div>`;
  try {
    let html;
    switch (r) {
      case "serveur": html = await pageServeur(); break;
      case "classements": html = await pageClassements(parts[1]); break;
      case "calendrier": html = await pageCalendrier(parts[1], parts[2]); break;
      case "jour": html = await pageJour(parts[1]); break;
      case "semaine": html = await pageSemaine(parts[1]); break;
      case "mois": html = await pageMois(parts[1]); break;
      case "comparer": html = await pageComparer(parts[1], parts[2]); break;
      case "annee": html = await pageAnnee(parts[1]); break;
      case "heures": html = await pageHeures(parts[1], parts[2]); break;
      case "joueur": html = await pageJoueur(parts[1]); break;
      case "moi": html = await pageMoi(); break;
      case "staff": html = await pageStaff(parts[1], parts[2]); break;
      case "connexion": html = pageConnexion(queryPart && queryPart.includes("expire")); break;
      case "lien-invalide": html = parch("Lien invalide", `<p>Ce lien personnel n'existe pas ou a été remplacé. Tape <b>/stats</b> en jeu pour en obtenir un nouveau.</p>`); break;
      default: html = parch("", `<p class="empty">Page inconnue.</p>`);
    }
    app.innerHTML = html;
    bindChartLinks();
    const pick = document.getElementById("pick");
    if (pick) pick.onchange = () => location.hash = "#/jour/" + pick.value;
  } catch (e) {
    if (e.status === 403 && SESSION.level !== "staff") app.innerHTML = err(e) + (e.message.includes("staff") ? pageConnexion() : "");
    else app.innerHTML = err(e);
  }
}

document.getElementById("burger").onclick = () => document.getElementById("side").classList.toggle("open");
window.addEventListener("hashchange", route);
loadSession().then(route);
