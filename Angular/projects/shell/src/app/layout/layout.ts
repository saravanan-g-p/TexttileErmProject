import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Api, LocationRow, Page, SITE_TYPES, Session } from '@erp/shared';
import { FEDERATION_MANIFEST, RUNTIME_CONFIG } from '../core/config/config-tokens';
import { SHELL_MODULES, availableModules } from '../core/federation/shell-modules';
import { NAV } from '../core/nav';

/** Signed-in frame: top bar with working location and account, and the permission-aware navigation. */
@Component({
  selector: 'erp-layout',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './layout.html',
  styleUrl: './layout.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Layout {
  protected readonly config = inject(RUNTIME_CONFIG);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);

  protected readonly locations = signal<LocationRow[]>([]);
  protected readonly menuOpen = signal(false);
  private readonly missingRemotes = SHELL_MODULES.filter(
    (m) => !availableModules(inject(FEDERATION_MANIFEST)).includes(m),
  ).map((m) => `/${m.path}`);
  protected readonly nav = computed(() =>
    NAV.map((group) => ({
      label: group.label,
      items: group.items.filter(
        (item) =>
          !this.missingRemotes.includes(item.path) &&
          (item.permissions.length === 0 || this.session.has(...item.permissions)),
      ),
    })).filter((group) => group.items.length > 0),
  );

  constructor() {
    inject(Api)
      .get<Page<LocationRow>>('master-data/v1/locations', { active: true, size: 200 })
      .subscribe({
        next: (page) =>
          this.locations.set(
            page.items.filter(
              (l) => SITE_TYPES.includes(l.locationType) && this.session.canAccessLocation(l.id),
            ),
          ),
        error: () => this.locations.set([]),
      });
  }

  protected choose(id: string): void {
    this.session.selectLocation(id || null);
  }

  protected signOut(): void {
    this.session.logout();
    void this.router.navigateByUrl('/login');
  }
}
