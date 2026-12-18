// KBO 공식 홈페이지에서 삼성 라이온즈의 일정과 결과를 받아 data/games.json 에 저장합니다.
// GitHub Actions 가 하루에 몇 번 실행합니다. 직접 실행: node scripts/update.mjs
import { readFile, writeFile } from "node:fs/promises";

const TEAM = "삼성", CODE = "SS", SEASON = Number(process.env.SEASON ?? 2027);
const URL_BASE = "https://www.koreabaseball.com/ws/Schedule.asmx/GetScheduleList";
const OUT = new URL("../data/games.json", import.meta.url);

const strip = s => String(s ?? "").replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").trim();

export function parseMonth(json, year) {
  const out = [];
  let date = null;
  for (const { row } of json.rows ?? []) {
    let cells = row;
    if (cells[0]?.Class === "day") {
      const m = strip(cells[0].Text).match(/^(\d+)\.(\d+)/);
      if (m) date = `${year}-${m[1].padStart(2, "0")}-${m[2].padStart(2, "0")}`;
      cells = cells.slice(1);
    }
    const play = cells.find(c => c.Class === "play");
    const m = play && String(play.Text).match(/^<span>([^<]*)<\/span><em>(.*)<\/em><span>([^<]*)<\/span>$/);
    if (!m || !date) continue;
    const away = m[1].trim(), home = m[3].trim();
    if (away !== TEAM && home !== TEAM) continue;
    const scores = [...m[2].matchAll(/<span class="\w+">(\d+)<\/span>/g)].map(x => Number(x[1]));
    const isHome = home === TEAM;
    let result = null;
    if (scores.length === 2) {
      const my = isHome ? scores[1] : scores[0], op = isHome ? scores[0] : scores[1];
      result = { my, op, w: my > op ? "승" : my < op ? "패" : "무" };
    }
    const note = strip(cells[7]?.Text);
    out.push({
      date,
      time: strip(cells[0]?.Text),
      home: isHome,
      op: isHome ? away : home,
      park: strip(cells[6]?.Text),
      result,
      note: note && note !== "-" ? note : "",
    });
  }
  return out;
}

// 팀 순위 표(TeamRankDaily)에서 우리 팀 줄을 찾습니다. 표의 날짜가 이번 시즌이 아니면(개막 전) null.
export function parseStanding(html, season, team = TEAM) {
  const date = (html.match(/lblSearchDateTitle"[^>]*>(\d{4})\.(\d{2})\.(\d{2})</) ?? []).slice(1);
  if (date.length !== 3 || Number(date[0]) !== season) return null;
  const table = html.slice(html.indexOf('class="tData"'));
  const body = table.slice(0, table.indexOf("</table>"));
  for (const tr of body.split("<tr").slice(1)) {
    const td = [...tr.matchAll(/<td[^>]*>([\s\S]*?)<\/td>/g)].map(m => strip(m[1]));
    if (td[1] !== team) continue;
    return { rank: Number(td[0]), games: Number(td[2]), w: Number(td[3]), l: Number(td[4]), d: Number(td[5]), pct: td[6], gb: td[7], streak: td[9], date: date.join("-") };
  }
  return null;
}

async function main() {
  const games = [];
  for (let month = 3; month <= 11; month++) {
    // KBO 일정 페이지가 쓰는 것과 같은 방식(POST, 폼 형식)으로 요청합니다.
    const body = `leId=1&srIdList=${encodeURIComponent("0,9,6")}&seasonId=${SEASON}&gameMonth=${String(month).padStart(2, "0")}&teamId=${CODE}`;
    const r = await fetch(URL_BASE, { method: "POST", body, headers: { "User-Agent": "Mozilla/5.0 (samsung-schedule-app)", "Accept": "application/json, text/javascript, */*", "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8", "X-Requested-With": "XMLHttpRequest" } });
    const text = await r.text();
    if (!r.ok || !text.trimStart().startsWith("{")) throw new Error(`KBO ${month}월: HTTP ${r.status}, ${r.headers.get("content-type")}, ${r.url}\n제목: ${(text.match(/<title>([\s\S]*?)<\/title>/i) ?? [])[1]?.trim()}\n본문: ${text.replace(/<script[\s\S]*?<\/script>/gi, "").replace(/<style[\s\S]*?<\/style>/gi, "").replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").trim().slice(0, 400)}`);
    games.push(...parseMonth(JSON.parse(text), SEASON));
  }
  if (games.length < 100) throw new Error(`경기가 ${games.length}개뿐이라 저장하지 않습니다 (KBO 응답 형식이 바뀌었을 수 있음)`);
  games.sort((a, b) => a.date.localeCompare(b.date) || a.time.localeCompare(b.time));

  // 순위: 첫 경기 결과가 나온 뒤부터. 실패해도 일정·결과 저장은 계속합니다.
  let standing = null;
  if (games.some(g => g.result)) {
    try {
      const r = await fetch("https://www.koreabaseball.com/Record/TeamRank/TeamRankDaily.aspx", { headers: { "User-Agent": "Mozilla/5.0 (samsung-schedule-app)" } });
      if (r.ok) standing = parseStanding(await r.text(), SEASON);
    } catch (e) { console.error("순위 받기 실패: " + e.message); }
  }

  let old = null;
  try { old = JSON.parse(await readFile(OUT, "utf8")); } catch {}
  if (!standing && old?.standing && old.season === SEASON) standing = old.standing; // 순위를 못 받으면 지난 순위 유지
  if (old && JSON.stringify(old.games) === JSON.stringify(games) && JSON.stringify(old.standing ?? null) === JSON.stringify(standing)) { console.log("변경 없음"); return; }
  await writeFile(OUT, JSON.stringify({ team: TEAM, season: SEASON, updated: new Date().toISOString(), standing, games }, null, 1) + "\n");
  console.log(`저장: ${games.length}경기, 결과 ${games.filter(g => g.result).length}경기, 순위 ${standing ? standing.rank + "위" : "없음"}`);
}

// KBO는 해외 서버(GitHub)의 접속에 에러 페이지를 보내는 경우가 많습니다. 그때는 실패로 두지 않고 넘어갑니다.
// (결과·순위는 안드로이드 앱이 휴대폰에서 직접 받아옵니다.)
if (import.meta.url === `file://${process.argv[1]}`) main().catch(e => { console.warn("이번에는 KBO 데이터를 받지 못했습니다: " + e.message.split("\n")[0]); });
