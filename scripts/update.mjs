// 다음(Daum) 스포츠에서 삼성 라이온즈의 일정·결과·순위를 받아 data/games.json 에 저장합니다.
// GitHub Actions 가 하루 여러 번 실행합니다. 직접 실행: node scripts/update.mjs
// (KBO 공식 홈페이지의 데이터 주소는 KBO 화면 밖에서 온 요청을 막아서, 다음 스포츠를 씁니다.)
import { readFile, writeFile } from "node:fs/promises";

const TEAM = "삼성", SEASON = Number(process.env.SEASON ?? 2027);
const API = "https://sports.daum.net/api/arms";
const OUT = new URL("../data/games.json", import.meta.url);

// 구장 이름 → 짧은 이름 (달력·위젯에서 쓰는 이름)
export function parkOf(field = "") {
  const f = field.replace(/\s/g, "");
  const map = [["잠실", "잠실"], ["대구", "대구"], ["랜더스", "문학"], ["인천", "문학"], ["문학", "문학"], ["챔피언스", "광주"], ["광주", "광주"], ["수원", "수원"], ["위즈파크", "수원"], ["사직", "사직"], ["창원", "창원"], ["NC파크", "창원"], ["대전", "대전"], ["한화생명", "대전"], ["고척", "고척"], ["포항", "포항"], ["울산", "울산"], ["청주", "청주"]];
  for (const [k, v] of map) if (f.includes(k)) return v;
  return field.split(" ")[0] || field;
}

const hhmm = t => (t && t.length >= 4 ? `${t.slice(0, 2)}:${t.slice(2, 4)}` : t || "");

// 다음 스포츠 일정 한 덩어리 → 앱 형식 경기 목록 (삼성 경기만)
export function parseSchedule(json) {
  const out = [];
  for (const list of Object.values(json?.document?.schedule ?? {})) {
    for (const g of list) {
      if (g.homeTeamName !== TEAM && g.awayTeamName !== TEAM) continue;
      if (g.gameType?.gameTypeId && g.gameType.gameTypeId !== 2) continue; // 정규시즌만 (시범경기·포스트시즌 제외)
      const home = g.homeTeamName === TEAM, d = g.startDate;
      const status = String(g.gameStatus || "").toUpperCase();
      let result = null;
      if (status === "END" && g.homeResult !== undefined && g.homeResult !== null && g.homeResult !== "") {
        const my = Number(home ? g.homeResult : g.awayResult), op = Number(home ? g.awayResult : g.homeResult);
        result = { my, op, w: my > op ? "승" : my < op ? "패" : "무" };
      }
      out.push({
        date: `${d.slice(0, 4)}-${d.slice(4, 6)}-${d.slice(6, 8)}`,
        time: hhmm(g.startTime),
        home,
        op: home ? g.awayTeamName : g.homeTeamName,
        park: parkOf(g.fieldName),
        result,
        note: status === "CANCEL" ? "경기취소" : status === "SUSPENDED" ? "서스펜디드" : "",
        tv: g.op?.broadcast ?? "",
        daumId: g.gameId,
        myStarter: (home ? g.homeStartPitcher : g.awayStartPitcher) || "",
        opStarter: (home ? g.awayStartPitcher : g.homeStartPitcher) || "",
      });
    }
  }
  return out;
}

export function parseRank(json, season) {
  const t = (json?.document?.list ?? []).find(x => x.cpTeamId === "SS" || x.shortNameKo === TEAM);
  if (!t?.rank?.rank) return null;
  const r = t.rank;
  return { rank: r.rank, games: r.game, w: r.win, l: r.loss, d: r.draw, pct: String(r.wpct ?? ""), gb: String(r.gb ?? "").replace(/\.0$/, ""), streak: r.streak ?? "", date: `${season}` };
}

async function get(url) {
  const r = await fetch(url, { headers: { "User-Agent": "samsung-schedule-app/1.0", "Accept": "application/json" } });
  const text = await r.text();
  if (!r.ok || !text.trimStart().startsWith("{")) throw new Error(`HTTP ${r.status}: ${text.slice(0, 120)}`);
  return JSON.parse(text);
}

async function main() {
  const games = [];
  for (let m = 3; m <= 11; m++) {
    const from = `${SEASON}${String(m).padStart(2, "0")}01`, to = `${SEASON}${String(m).padStart(2, "0")}${new Date(SEASON, m, 0).getDate()}`;
    games.push(...parseSchedule(await get(`${API}/SPORTS_SCHEDULE?leagueCode=kbo&fromDate=${from}&toDate=${to}&seasonKey=${SEASON}`)));
  }
  if (games.length < 100) throw new Error(`삼성 경기가 ${games.length}개뿐이라 저장하지 않습니다 (데이터 형식이 바뀌었을 수 있음)`);
  games.sort((a, b) => a.date.localeCompare(b.date) || a.time.localeCompare(b.time));

  let standing = null;
  if (games.some(g => g.result)) {
    try { standing = parseRank(await get(`${API}/SPORTS_TEAM_RANK?leagueCode=kbo&seasonKey=${SEASON}`), SEASON); }
    catch (e) { console.error("순위 받기 실패: " + e.message); }
  }

  let old = null;
  try { old = JSON.parse(await readFile(OUT, "utf8")); } catch {}
  if (!standing && old?.standing && old.season === SEASON) standing = old.standing;
  if (old && JSON.stringify(old.games) === JSON.stringify(games) && JSON.stringify(old.standing ?? null) === JSON.stringify(standing)) { console.log("변경 없음"); return; }
  await writeFile(OUT, JSON.stringify({ team: TEAM, season: SEASON, source: "다음 스포츠", updated: new Date().toISOString(), standing, games }, null, 1) + "\n");
  console.log(`저장: ${games.length}경기, 결과 ${games.filter(g => g.result).length}경기, 순위 ${standing ? standing.rank + "위" : "없음"}`);
}

if (import.meta.url === `file://${process.argv[1]}`) main().catch(e => { console.error(e.message); process.exit(1); });
