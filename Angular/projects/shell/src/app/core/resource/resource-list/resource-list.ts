import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, DataTable, Lookup, LookupSource, Lookups, Notify, Page, Session } from '@erp/shared';
import { Subject, debounceTime, switchMap, tap } from 'rxjs';
import { ResourceDef } from '../resource';

/** Generic list for a {@link ResourceDef}: filters, paging and the way into the form. */
@Component({
  selector: 'erp-resource-list',
  imports: [DataTable, FormsModule, RouterLink, Lookup],
  templateUrl: './resource-list.html',
  styleUrl: './resource-list.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ResourceList {
  protected readonly def = inject(ActivatedRoute).snapshot.data['def'] as ResourceDef;
  protected readonly session = inject(Session);
  protected readonly lookups = inject(Lookups);
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly notify = inject(Notify);

  protected readonly rows = signal<Record<string, unknown>[]>([]);
  protected readonly page = signal<Page<unknown> | null>(null);
  protected readonly loading = signal(true);
  protected readonly filters: Record<string, string> = {};
  protected readonly sources = new Map<string, LookupSource>();
  private readonly reload = new Subject<number>();

  constructor() {
    for (const f of this.def.filters ?? []) {
      if (f.lookup) {
        this.sources.set(f.key, f.lookup(this.lookups));
      }
    }
    this.reload
      .pipe(
        debounceTime(150),
        tap(() => this.loading.set(true)),
        switchMap((page) =>
          this.api.get<Page<Record<string, unknown>> | Record<string, unknown>[]>(this.def.api, {
            ...this.def.listQuery,
            ...this.filters,
            page,
            size: 50,
          }),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe({
        next: (result) => {
          this.loading.set(false);
          if (Array.isArray(result)) {
            this.rows.set(result);
            this.page.set(null);
          } else {
            const items = (result as Page<Record<string, unknown>>).items ?? [];
            this.rows.set(items);
            this.page.set(result as Page<unknown>);
          }
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.notify.error(error);
        },
      });
    this.reload.next(0);
  }

  protected filter(key: string, value: string | null): void {
    this.filters[key] = value ?? '';
    this.reload.next(0);
  }

  protected goTo(page: number): void {
    this.reload.next(page);
  }

  protected open(row: Record<string, unknown>): void {
    void this.router.navigate([this.def.route, row['id']]);
  }
}
