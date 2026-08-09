#!/usr/bin/env node
import { chromium } from 'playwright';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('usage: node scripts/playwright-secure-store-check.mjs <url>');
  process.exit(2);
}

const endpoint = path => new URL(path, baseUrl).toString();
const credentials = {
  email: 'e2e@athens.test',
  password: 'e2e-test-password-not-for-real-use',
  'display-name': 'E2E Test',
  'bootstrap-token': 'e2e-test-bootstrap-token-not-for-real-use',
};

function assert(condition, message, details = {}) {
  if (!condition) throw new Error(`${message}: ${JSON.stringify(details)}`);
}

async function json(response) {
  return response.json().catch(() => ({}));
}

const browser = await chromium.launch();
const adminContext = await browser.newContext();
const admin = await adminContext.newPage();
const memberContext = await browser.newContext();
const member = await memberContext.newPage();

try {
  let response = await admin.request.post(endpoint('/auth/bootstrap'), { data: credentials });
  if (response.status() === 403) {
    response = await admin.request.post(endpoint('/auth/login'), {
      data: { email: credentials.email, password: credentials.password },
    });
  }
  assert(response.ok(), 'admin bootstrap/login failed', { status: response.status() });

  const linkResponse = await admin.request.post(endpoint('/api/admin/invites/link'), {
    data: { role: 'member' },
  });
  const linkBody = await json(linkResponse);
  assert(linkResponse.status() === 201, 'link invitation failed', { status: linkResponse.status(), linkBody });
  assert(typeof linkBody.url === 'string' && linkBody.url.includes('athens_inv_'),
    'link invitation did not return its one-time URL');
  const inviteToken = decodeURIComponent(linkBody.url.split('/').pop());

  const pendingResponse = await admin.request.get(endpoint('/api/admin/users'));
  const pendingBody = await json(pendingResponse);
  const pending = pendingBody.invites?.find(invite =>
    invite['invite/uid'] === linkBody.invite?.['invite/uid']);
  assert(pending && !JSON.stringify(pending).includes(inviteToken),
    'pending invitation listing is missing or exposes the raw token');

  const emailDisabled = await admin.request.post(endpoint('/api/admin/invites/email'), {
    data: { email: 'email-invite@athens.test', role: 'member' },
  });
  assert(emailDisabled.status() === 503 && !(await emailDisabled.text()).includes('athens_inv_'),
    'disabled email delivery must fail without a fallback URL');

  const memberEmail = 'secure-store-member@athens.test';
  const memberPassword = 'secure-store-member-password-not-for-real-use';
  const complete = await member.request.post(endpoint('/auth/complete-invite'), {
    data: {
      'invite-token': inviteToken,
      email: memberEmail,
      password: memberPassword,
      'display-name': 'SecureStore Member',
    },
  });
  const completed = await json(complete);
  const memberUid = completed['user/uid'];
  assert(complete.status() === 200 && memberUid, 'link claim failed', { status: complete.status(), completed });

  const reused = await member.request.post(endpoint('/auth/complete-invite'), {
    data: {
      'invite-token': inviteToken,
      email: 'attacker@athens.test',
      password: memberPassword,
      'display-name': 'Attacker',
    },
  });
  assert(reused.status() === 400, 'invitation token was reusable', { status: reused.status() });

  const profile = await member.request.post(endpoint('/api/users/profile'), {
    data: { 'display-name': 'SecureStore Member Updated' },
  });
  assert(profile.status() === 200, 'profile update failed', { status: profile.status() });
  const directory = await member.request.get(endpoint('/api/users'));
  const directoryBody = await json(directory);
  assert(directory.status() === 200
    && directoryBody.users?.some(user => user['user/uid'] === memberUid
      && user['user/display-name'] === 'SecureStore Member Updated'),
  'SecureStore directory did not reflect the profile update');

  const memberAdminBefore = await member.request.get(endpoint('/api/admin/users'));
  assert(memberAdminBefore.status() === 403, 'member unexpectedly had admin access');

  const tokenResponse = await member.request.post(endpoint('/api/tokens'), {
    data: { 'display-name': 'Playwright contract' },
  });
  const token = await json(tokenResponse);
  assert(tokenResponse.status() === 200 && token['token/value']?.startsWith('athens_pat_'),
    'PAT creation failed', { status: tokenResponse.status() });
  const listedResponse = await member.request.get(endpoint('/api/tokens'));
  const listed = await json(listedResponse);
  assert(listedResponse.status() === 200
    && listed.tokens?.some(item => item['api-token/uid'] === token['token/uid'])
    && !JSON.stringify(listed).includes(token['token/value']),
  'PAT listing is missing or exposed raw token material');
  const bearerBefore = await member.request.get(endpoint('/api/v1/pages'), {
    headers: { Authorization: `Bearer ${token['token/value']}` },
  });
  assert(bearerBefore.status() === 200, 'active PAT was not authorized', { status: bearerBefore.status() });

  const promote = await admin.request.post(endpoint(`/api/admin/users/${memberUid}/role`), {
    data: { role: 'admin' },
  });
  assert(promote.status() === 200, 'admin promotion failed', { status: promote.status() });
  const memberAdminAfter = await member.request.get(endpoint('/api/admin/users'));
  assert(memberAdminAfter.status() === 200, 'role change was not live on the next request');

  const revoke = await admin.request.post(endpoint(`/api/admin/users/${memberUid}/revoke`));
  assert(revoke.status() === 200, 'account revocation failed', { status: revoke.status() });
  const revokedSession = await member.request.get(endpoint('/auth/session'));
  const revokedBearer = await member.request.get(endpoint('/api/v1/pages'), {
    headers: { Authorization: `Bearer ${token['token/value']}` },
  });
  assert(revokedSession.status() === 401 && revokedBearer.status() === 401,
    'revocation was not effective on the next session and bearer requests',
    { session: revokedSession.status(), bearer: revokedBearer.status() });

  const adminSession = await admin.request.get(endpoint('/auth/session'));
  const adminBody = await json(adminSession);
  const lastAdminDemotion = await admin.request.post(
    endpoint(`/api/admin/users/${adminBody['user/uid']}/role`),
    { data: { role: 'member' } },
  );
  assert(lastAdminDemotion.status() === 400, 'last active admin could be demoted');

  console.log(JSON.stringify({
    summary: 'PASS',
    checks: [
      'one-time-link-invite', 'no-email-fallback', 'profile-directory',
      'pat-secret-once', 'live-role', 'live-revocation', 'last-admin',
    ],
  }));
} catch (error) {
  console.error(JSON.stringify({ summary: 'FAIL', error: error.message }));
  process.exitCode = 1;
} finally {
  await memberContext.close();
  await adminContext.close();
  await browser.close();
}
