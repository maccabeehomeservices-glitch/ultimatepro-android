// Staging only: moves the TEST job the way the office would, so the app can be checked after each move.
// JOB_EMAIL / JOB_PASSWORD / JOB_ID come from backend/tests/helpers/two-company-fixture.js.
const api = 'https://ultimatecrm-backend-staging.up.railway.app/api';
const head = (t) => { const h = { 'Content-Type': 'application/json' }; if (t) h.Authorization = 'Bearer ' + t; return h; };
if (!output.token) output.token = json(http.post(api + '/auth/login', { headers: head(), body: JSON.stringify({ email: JOB_EMAIL, password: JOB_PASSWORD }) }).body).token;
const send = (method, path, body) => {
  const r = http.request(api + '/jobs/' + JOB_ID + path, { method: method, headers: head(output.token), body: JSON.stringify(body) });
  if (r.status !== 200) throw new Error(method + ' ' + path + ' ' + r.status + ' ' + r.body);
};
if (MOVE === 'date') send('PUT', '', { scheduled_local: YESTERDAY + 'T10:00', scheduled_end_local: YESTERDAY + 'T12:00' });
else if (MOVE === 'close_date') send('PATCH', '/close-date', { close_date: YESTERDAY });
else send('POST', '/status', { status: MOVE });
