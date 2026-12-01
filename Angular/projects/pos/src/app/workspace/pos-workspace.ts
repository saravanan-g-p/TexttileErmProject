import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Api, LocationRow, Page, SITE_TYPES, Session } from '@erp/shared';
import { POS } from '../pos-api';

/** The counter: the site being billed, and tabs for billing, bills, returns and the day close. */
@Component({
  selector: 'pos-workspace',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './pos-workspace.html',
  styleUrl: './pos-workspace.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PosWorkspace {
  protected readonly session = inject(Session);
  protected readonly sites = signal<LocationRow[]>([]);
  protected readonly site = computed(
    () => this.sites().find((s) => s.id === this.session.currentLocationId()) ?? null,
  );
  protected readonly tabs = computed(() =>
    [
      { path: 'bill', label: 'New bill', show: this.session.has(POS.BILL_CREATE) },
      {
        path: 'bills',
        label: 'Bills',
        show: this.session.has(POS.BILL_CREATE, POS.BILL_CANCEL, POS.RETURN_CREATE, POS.DAY_CLOSE),
      },
      { path: 'returns', label: 'Returns', show: this.session.has(POS.RETURN_CREATE) },
      { path: 'day', label: 'Day close', show: this.session.has(POS.DAY_CLOSE, POS.BILL_CREATE) },
    ].filter((t) => t.show),
  );

  constructor() {
    inject(Api)
      .get<Page<LocationRow>>('master-data/v1/locations', { active: true, size: 200 })
      .subscribe({
        next: (page) =>
          this.sites.set(
            page.items.filter(
              (l) => SITE_TYPES.includes(l.locationType) && this.session.canAccessLocation(l.id),
            ),
          ),
        error: () => this.sites.set([]),
      });
  }

  protected choose(id: string): void {
    this.session.selectLocation(id || null);
  }
}
