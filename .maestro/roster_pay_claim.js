// The roster tech taps "I paid with Zelle" on the report link (same POST the web page sends).
// RR_TOKEN comes from backend/scripts/qa/roster-pay-fixture.js (staging only).
const base = 'https://ultimatecrm-backend-staging.up.railway.app/api/public/roster-pay/' + RR_TOKEN;
const page = json(http.get(base).body);
const r = http.post(base + '/zelle', { headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ from: page.period.from, to: page.period.to, note: 'TEST Maestro' }) });
output.claim = r.status;
