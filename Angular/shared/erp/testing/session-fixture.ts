import { SessionUser } from '../auth/session';

/** Test helper: stores a signed-in session the way the login does, before the Session service is created. */
export function storeTestSession(
  permissions: string[],
  defaultLocationId: string | null = null,
): SessionUser {
  const user: SessionUser = {
    id: '00000000-0000-7000-8000-000000000001',
    username: 'tester',
    displayName: 'Test User',
    permissions,
    allLocations: true,
    locationIds: [],
    defaultLocationId,
    mustChangePassword: false,
  };
  sessionStorage.setItem(
    'erp.session',
    JSON.stringify({ token: 't', expiresAt: new Date(Date.now() + 3_600_000).toISOString(), user }),
  );
  localStorage.removeItem('erp.location');
  return user;
}
