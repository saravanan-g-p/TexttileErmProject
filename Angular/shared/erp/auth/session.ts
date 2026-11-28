import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, firstValueFrom, tap } from 'rxjs';
import { Api } from '../api/api';

export interface SessionUser {
  readonly id: string;
  readonly username: string;
  readonly displayName: string;
  readonly permissions: string[];
  readonly allLocations: boolean;
  readonly locationIds: string[];
  readonly defaultLocationId: string | null;
  readonly mustChangePassword: boolean;
}

interface LoginResponse {
  readonly accessToken: string;
  readonly expiresAt: string;
  readonly user: SessionUser;
}

interface Stored {
  readonly token: string;
  readonly expiresAt: string;
  readonly user: SessionUser;
}

const STORAGE_KEY = 'erp.session';
const LOCATION_KEY = 'erp.location';

/**
 * The signed-in user and their access token. Kept in sessionStorage, so a closed tab signs out and the
 * shell and the POS remote (separate bundles) read the same session. The token is short-lived; when it
 * expires the next call answers 401 and the user signs in again.
 */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly api = inject(Api);
  private readonly state = signal<Stored | null>(read());
  private readonly location = signal<string | null>(readLocation());

  readonly user = computed(() => this.state()?.user ?? null);
  readonly signedIn = computed(() => this.valid(this.state()));
  readonly permissions = computed(() => new Set(this.state()?.user.permissions ?? []));
  /** The location the user is working at: their choice, else their default. */
  readonly currentLocationId = computed(
    () => this.location() ?? this.user()?.defaultLocationId ?? null,
  );

  token(): string | null {
    const stored = this.state();
    return this.valid(stored) ? stored!.token : null;
  }

  has(...permissions: string[]): boolean {
    const held = this.permissions();
    return permissions.some((p) => held.has(p));
  }

  canAccessLocation(locationId: string): boolean {
    const user = this.user();
    return !!user && (user.allLocations || user.locationIds.includes(locationId));
  }

  login(username: string, password: string): Observable<LoginResponse> {
    return this.api
      .post<LoginResponse>('master-data/v1/auth/login', { username, password })
      .pipe(
        tap((response) =>
          this.store({
            token: response.accessToken,
            expiresAt: response.expiresAt,
            user: response.user,
          }),
        ),
      );
  }

  async changePassword(currentPassword: string, newPassword: string): Promise<void> {
    await firstValueFrom(
      this.api.post('master-data/v1/auth/change-password', { currentPassword, newPassword }),
    );
    const user = await firstValueFrom(this.api.get<SessionUser>('master-data/v1/auth/me'));
    const stored = this.state();
    if (stored) {
      this.store({ ...stored, user });
    }
  }

  selectLocation(locationId: string | null): void {
    this.location.set(locationId);
    try {
      if (locationId) {
        localStorage.setItem(LOCATION_KEY, locationId);
      } else {
        localStorage.removeItem(LOCATION_KEY);
      }
    } catch {
      // Storage may be unavailable (private mode); the choice then lasts for this page only.
    }
  }

  logout(): void {
    this.state.set(null);
    try {
      sessionStorage.removeItem(STORAGE_KEY);
    } catch {
      // Nothing stored.
    }
  }

  private store(value: Stored): void {
    this.state.set(value);
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(value));
    } catch {
      // The session then lasts for this page only.
    }
  }

  private valid(stored: Stored | null): boolean {
    return !!stored && Date.parse(stored.expiresAt) > Date.now();
  }
}

function read(): Stored | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as Stored) : null;
  } catch {
    return null;
  }
}

function readLocation(): string | null {
  try {
    return localStorage.getItem(LOCATION_KEY);
  } catch {
    return null;
  }
}
