// End-to-end test of the web app against a running backend.
//   WEB_URL=http://localhost:4173 API_URL=http://localhost:8080 node e2e/run.mjs
// Walks the main journeys as a phone user: owner sign-up and setup, filling a bed,
// rent collection and receipt, tenant app (pay claim, meals, request), staff
// confirmation, every module screen, and Telugu/Hindi rendering. Saves screenshots.
import { createRequire } from 'node:module';
import { mkdirSync } from 'node:fs';

const require = createRequire(import.meta.url);
const { chromium, devices } = require('playwright');
const WEB = process.env.WEB_URL || 'http://localhost:4173';
const API = process.env.API_URL || 'http://localhost:8080';
const SHOTS = process.env.SHOTS || 'e2e/screenshots';
mkdirSync(SHOTS, { recursive: true });

const results = [];
const check = (name, ok, detail = '') => { results.push({ name, ok }); console.log(`  [${ok ? 'PASS' : 'FAIL'}] ${name}${!ok && detail ? '  -> ' + detail : ''}`); };
const mobile = () => '9' + Array.from({ length: 9 }, () => Math.floor(Math.random() * 10)).join('');

const browser = await chromium.launch();
const ctx = await browser.newContext({ ...devices['Pixel 7'] });
const opened = [];
await ctx.addInitScript(() => { window.open = (u) => { window.__opened = (window.__opened || []).concat(u); return null; }; });
const errors = [];
const page = await ctx.newPage();
page.on('pageerror', (e) => errors.push(String(e)));
const apiFailures = [];
page.on('response', (r) => { if (r.url().includes('/api/') && r.status() >= 400) apiFailures.push(`${r.status()} ${r.request().method()} ${r.url().replace(API, '')}`); });
page.on('requestfailed', (r) => { if (r.url().includes('/api/')) apiFailures.push(`FAILED ${r.method()} ${r.url().replace(API, '')} ${r.failure()?.errorText}`); });
page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) errors.push(m.text()); });
const shot = (n) => page.screenshot({ path: `${SHOTS}/${n}.png`, fullPage: true });
const lastOpened = () => page.evaluate(() => (window.__opened || []).slice(-1)[0]);

try {
  // ---------- 1. owner signs up ----------
  console.log('\n== Owner onboarding');
  const ownerMobile = mobile();
  await page.goto(WEB + '/login');
  await shot('01-login');
  await page.getByRole('link', { name: /Set up your PG/ }).click();
  await page.getByLabel('PG name').fill('Sri Rama PG');
  await page.getByLabel('Your name').fill('Rama Rao');
  await page.getByLabel('Mobile number').fill(ownerMobile);
  await page.getByLabel(/Choose a 4/).fill('4826');
  await page.getByRole('button', { name: 'Set up my PG' }).click();
  await page.waitForURL('**/profile');
  check('register lands on profile setup', page.url().endsWith('/profile'));

  // payments + branding
  await page.getByText('Payments and WhatsApp').click();
  await page.getByLabel('UPI ID for rent').fill('sriramapg@okhdfc');
  await page.getByLabel('PG WhatsApp number').fill('9876500000');
  await page.getByRole('button', { name: 'Save' }).click();
  await page.getByText('Saved').waitFor();
  await page.goto(WEB + '/settings/branding');
  await page.getByLabel('Landlord name').fill('Rama Rao');
  await page.getByRole('button', { name: 'Save' }).click();
  await page.getByText('Saved').first().waitFor();
  check('payment and brand settings saved', true);
  await page.goto(WEB + '/settings/properties');

  // property + room
  await page.getByRole('button', { name: 'Add a PG' }).click();
  await page.getByRole('dialog').getByLabel('PG name').fill('Madhapur Branch');
  await page.getByRole('dialog').getByLabel('Address').fill('Plot 12, Madhapur, Hyderabad');
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click();
  await page.getByText('Madhapur Branch').waitFor();
  check('property added', true);
  await page.getByText('Madhapur Branch').click();
  const d = page.getByRole('dialog');
  await d.getByLabel('Room number').fill('101');
  await d.getByLabel('Floor').fill('1');
  const rents = d.getByLabel('Monthly rent');
  await rents.nth(0).fill('8500');
  await rents.nth(1).fill('8500');
  await d.getByRole('button', { name: 'Add bed' }).click();
  await rents.nth(2).fill('7500');
  await shot('02-add-room');
  await d.getByRole('button', { name: 'Save' }).click();
  await page.getByText('Saved').waitFor();
  check('room with 3 beds added', true);

  // ---------- 2. fill a bed ----------
  console.log('\n== Beds & tenants');
  await page.getByRole('link', { name: 'Beds' }).click();
  await page.locator('.bed').first().waitFor();
  check('bed board shows 3 empty beds', (await page.locator('.bed.EMPTY').count()) === 3);
  await shot('03-bed-board-empty');
  await page.locator('.bed.EMPTY').first().click();
  const s = page.getByRole('dialog');
  await s.getByLabel('Name').fill('Ravi Kumar');
  await s.getByLabel('Mobile number').fill('9876543210');
  await s.getByLabel('Language').selectOption('te');
  await shot('04-fill-bed');
  await s.getByRole('button', { name: 'Fill this bed' }).click();
  await page.waitForURL(/\/tenants\/\d+$/);
  await page.getByText('Ravi Kumar').first().waitFor();
  check('tenant created and detail opened', true);
  await shot('05-tenant-detail');
  const tenantId = Number(page.url().split('/').pop());

  // second tenant for later screens
  await page.goto(WEB + '/beds');
  await page.locator('.bed.EMPTY').first().click();
  await page.getByRole('dialog').getByLabel('Name').fill('Anita Sharma');
  await page.getByRole('dialog').getByLabel('Mobile number').fill('9123456780');
  await page.getByRole('dialog').getByRole('button', { name: 'Fill this bed' }).click();
  await page.waitForURL(/\/tenants\/\d+$/);
  const anitaId = Number(page.url().split('/').pop());

  // ---------- 3. rent: mark paid -> receipt ----------
  console.log('\n== Rent');
  await page.goto(WEB + `/tenants/${tenantId}`);
  await page.getByRole('button', { name: 'Mark paid' }).first().click();
  const mp = page.getByRole('dialog');
  await mp.getByLabel(/Reference/).fill('UTR123456');
  await shot('06-mark-paid');
  await mp.getByRole('button', { name: /^Mark paid/ }).click();
  await page.getByText('Receipt ready').waitFor();
  const rno = await page.getByRole('dialog').locator('b').first().textContent();
  check('receipt issued', /^RCPT\/\d{4}-\d{2}\/\d{5}$/.test(rno || ''), rno);
  await page.getByRole('dialog').getByRole('button', { name: 'Send on WhatsApp' }).click();
  const wa = await lastOpened();
  check('receipt WhatsApp in Telugu', wa?.startsWith('https://wa.me/919876543210') && decodeURIComponent(wa).includes('రసీదు'), wa);
  await page.getByRole('dialog').getByRole('button', { name: 'Receipts' }).click();
  await page.frameLocator('iframe.doc-frame').getByText(rno).waitFor();
  check('branded receipt renders', true);
  await shot('07-receipt');
  await page.getByRole('dialog').getByRole('button', { name: 'Done' }).click();

  await page.goto(WEB + '/rent');
  await page.getByText('Anita Sharma').waitFor();
  check('rent list shows paid and unpaid', (await page.getByRole('tab', { name: /Paid 1/ }).count()) === 1 && (await page.getByRole('tab', { name: /Not paid 1/ }).count()) === 1);
  await shot('08-rent');

  // ---------- 4. tenant app ----------
  console.log('\n== Tenant app');
  const token = await page.evaluate(() => JSON.parse(localStorage.getItem('pgc.session')).token);
  const link = await (await fetch(`${API}/api/tenants/${anitaId}/app-link`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })).json();
  const tctx = await browser.newContext({ ...devices['Pixel 7'] });
  const tp = await tctx.newPage();
  tp.on('pageerror', (e) => errors.push('tenant: ' + e));
  await tp.goto(WEB + new URL(link.link).pathname);
  await tp.waitForURL('**/me');
  await tp.getByText('Hello, Anita').waitFor();
  check('magic link opens tenant app', true);
  const upi = await tp.getByRole('link', { name: 'Pay rent' }).getAttribute('href');
  check('UPI deep link with PG UPI id', upi?.startsWith('upi://pay?pa=sriramapg%40okhdfc'), upi);
  await tp.screenshot({ path: `${SHOTS}/09-tenant-home.png`, fullPage: true });
  await tp.getByRole('button', { name: "I've paid" }).click();
  await tp.getByRole('dialog').getByLabel(/Reference/).fill('UPI-777');
  await tp.getByRole('dialog').getByRole('button', { name: 'Send' }).click();
  await tp.getByText('Tenant says paid').waitFor();
  check('tenant claim sent', true);

  await tp.getByRole('link', { name: 'Food' }).click();
  await tp.locator('.li').nth(1).click(); // tomorrow
  await tp.getByRole('dialog').getByRole('button', { name: 'Eating' }).nth(2).click(); // dinner
  await tp.getByRole('dialog').getByRole('button', { name: 'Not eating' }).waitFor();
  await tp.keyboard.press('Escape');
  check('tenant skips a meal', true);
  await tp.screenshot({ path: `${SHOTS}/10-tenant-food.png`, fullPage: true });

  await tp.getByRole('link', { name: 'Help' }).click();
  await tp.getByRole('button', { name: 'New request' }).click();
  await tp.getByRole('tab', { name: 'Wi-Fi' }).click();
  await tp.getByLabel('Describe the problem').fill('Wi-Fi not working in room 101');
  const png = Buffer.from('89504E470D0A1A0A0000000D49484452000000010000000108060000001F15C4890000000D4944415478DA63F8CFC0F01F0005000201E2F5B5B50000000049454E44AE426082', 'hex');
  await tp.getByLabel(/Add a photo/).setInputFiles({ name: 'wifi.png', mimeType: 'image/png', buffer: png });
  await tp.getByRole('button', { name: 'Send' }).click();
  await tp.getByText('Wi-Fi not working in room 101').waitFor();
  check('tenant raises request with photo', true);
  await tp.screenshot({ path: `${SHOTS}/11-tenant-requests.png`, fullPage: true });

  // tenant in Hindi
  await tp.evaluate(() => localStorage.setItem('pgc.lang', 'hi'));
  await tp.goto(WEB + '/me');
  await tp.getByText('नमस्ते, Anita').waitFor();
  check('tenant app in Hindi', true);
  await tp.screenshot({ path: `${SHOTS}/12-tenant-hindi.png`, fullPage: true });

  // ---------- 5. owner confirms, works the request ----------
  console.log('\n== Owner follow-up');
  await page.goto(WEB + '/');
  await page.getByText(/says they’ve paid/).waitFor();
  check('home shows payment to confirm', true);
  await shot('13-home');
  await page.getByRole('button', { name: 'Review payments' }).click();
  await page.getByRole('button', { name: 'Confirm paid' }).click();
  await page.getByText(/Receipt ready RCPT/).waitFor();
  check('owner confirms tenant payment + receipt on WhatsApp', decodeURIComponent((await lastOpened()) || '').includes('RCPT/'));

  await page.goto(WEB + '/requests');
  await page.getByText(/Wi-Fi · Ravi Kumar|Wi-Fi · Anita Sharma/).click();
  await page.getByRole('dialog').getByRole('img', { name: 'Photo' }).waitFor();
  await page.getByRole('dialog').getByRole('button', { name: 'Start work' }).click();
  await page.getByRole('dialog').getByText('In progress').first().waitFor();
  await page.getByRole('dialog').getByRole('button', { name: 'Mark done' }).click();
  await page.getByRole('dialog').getByText('Done').first().waitFor();
  check('request started and finished', true);
  await shot('14-request');
  await page.keyboard.press('Escape');

  // ---------- 6. every other module renders ----------
  console.log('\n== Module screens');
  const screens = [
    ['/beds', '15-beds', '.bed.OCCUPIED'],
    ['/tenants', '16-tenants', 'text=Ravi Kumar'],
    ['/food', '17-food', 'text=Plates to cook'],
    ['/expenses?add=1', '18-expenses', 'role=dialog'],
    ['/wishes', '19-wishes', 'text=Festivals'],
    ['/staff', '20-staff', 'text=Rama Rao'],
    ['/insights', '21-insights', 'text=Collection rate'],
    ['/profile', '22-profile', 'text=Police register'],
    ['/receipts', '24-receipts', 'text=RCPT/'],
    ['/activity', '25-activity', 'text=recorded a payment'],
  ];
  for (const [path, name, sel] of screens) {
    await page.goto(WEB + path);
    await page.locator(sel).first().waitFor({ timeout: 10000 });
    await shot(name);
    check(`screen ${path}`, true);
  }
  // add an expense through the sheet
  await page.goto(WEB + '/expenses?add=1');
  await page.getByRole('dialog').getByLabel('Amount').fill('18000');
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click();
  await page.getByText('₹18,000').first().waitFor();
  check('expense added', true);

  // staff invite -> caretaker joins
  await page.goto(WEB + '/staff');
  await page.getByRole('button', { name: '+ Invite staff' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Suresh');
  await page.getByRole('dialog').getByLabel('Mobile number').fill(mobile());
  await page.getByRole('dialog').getByRole('button', { name: 'Send' }).click();
  const inviteLink = await page.getByRole('dialog').locator('p.small').textContent();
  check('staff invite link created', inviteLink?.includes('/join?token='));
  const sctx = await browser.newContext({ ...devices['Pixel 7'] });
  const sp = await sctx.newPage();
  await sp.goto(WEB + '/join?token=' + inviteLink.split('token=')[1]);
  await sp.getByLabel(/Choose a 4/).fill('5937');
  await sp.getByRole('button', { name: 'Set PIN' }).click();
  await sp.waitForURL(WEB + '/');
  await sp.getByText(/rent collected/).waitFor();
  check('caretaker joins and sees home', (await sp.getByRole('link', { name: 'Insights' }).count()) === 0);
  await sp.goto(WEB + '/profile');
  await sp.getByText('Language').waitFor();
  check('caretaker has no Staff/Insights menu', (await sp.getByText('Staff', { exact: true }).count()) === 0 && (await sp.getByText('Insights').count()) === 0);

  // police register
  await page.goto(WEB + '/police-register');
  await page.frameLocator('iframe.doc-frame').getByText('Tenant register').waitFor();
  check('police register renders', true);

  // ---------- 7. Telugu UI ----------
  await page.evaluate(() => localStorage.setItem('pgc.lang', 'te'));
  await page.goto(WEB + '/');
  await page.getByText(/అద్దె వసూలు/).first().waitFor();
  check('owner app in Telugu', true);
  await shot('23-home-telugu');

  // ---------- 8. logout / guards ----------
  await page.evaluate(() => localStorage.setItem('pgc.lang', 'en'));
  await page.goto(WEB + '/profile');
  await page.getByText('Log out').click();
  await page.waitForURL('**/login');
  await page.goto(WEB + '/rent');
  const redirected = await page.waitForURL('**/login', { timeout: 5000 }).then(() => true, () => false);
  check('logged-out user is sent to login', redirected, page.url());
  const login = page;
  await login.getByLabel('Mobile number').fill(ownerMobile);
  await login.getByLabel('PIN').fill('0000');
  await login.getByRole('button', { name: 'Log in' }).click();
  await login.getByText('Mobile number or PIN is wrong').waitFor();
  check('wrong PIN shows message', true);

  check('no JavaScript errors', errors.length === 0, errors.slice(0, 3).join(' | '));
} catch (e) {
  check('journey completed', false, String(e).slice(0, 400));
  await shot('zz-failure').catch(() => {});
  console.log('API errors seen by the owner page:\n  ' + apiFailures.slice(-15).join('\n  '));
} finally {
  await browser.close();
}

const passed = results.filter((r) => r.ok).length;
console.log(`\n${passed}/${results.length} e2e checks passed`);
process.exit(passed === results.length ? 0 : 1);
