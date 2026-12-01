import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDatePipe,
  Lookup,
  LookupSource,
  MoneyPipe,
  Page,
  QtyPipe,
  Session,
  round2,
  toNumber,
} from '@erp/shared';
import { firstValueFrom, map } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { Grn } from '../grn-editor/grn-editor';

interface ReturnLine {
  readonly id: string;
  readonly grnLineId: string;
  readonly sku: string;
  readonly quantity: number;
  readonly unitPrice: number;
  readonly amount: number;
}

interface PurchaseReturn {
  readonly id: string;
  readonly number: string;
  readonly grnId: string;
  readonly grnNumber: string;
  readonly vendorName: string;
  readonly returnDate: string;
  readonly reason: string;
  readonly totalValue: number;
  readonly debitNoteId: string | null;
  readonly debitNoteNumber: string | null;
  readonly lines: ReturnLine[];
}

/** A rejected quantity or unit that can go back to the vendor. */
interface Returnable {
  readonly key: string;
  readonly grnLineId: string;
  readonly grnUnitId: string | null;
  readonly label: string;
  readonly uom: string;
  readonly max: number;
  readonly unitPrice: number;
  include: boolean;
  quantity: number | null;
}

/** Return rejected goods from a posted GRN to the vendor; a debit note is raised for the value. */
@Component({
  selector: 'erp-return-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, QtyPipe, ErpDatePipe],
  templateUrl: './return-editor.html',
  styleUrl: './return-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class ReturnEditor {
  protected readonly doc = inject(DocState<PurchaseReturn & { version?: number }>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute).snapshot;

  protected readonly id = this.route.paramMap.get('id');
  protected readonly grn = signal<Grn | null>(null);
  protected readonly items = signal<Returnable[]>([]);
  protected readonly canManage = computed(() => this.session.has(P.PURCHASE_RETURN_MANAGE));
  protected form = { reason: '', taxAmount: null as number | null };

  /** Posted receipts, searched by number. */
  protected readonly grns: LookupSource<Grn> = {
    search: (q) =>
      this.doc.api.get<Page<Grn>>('purchase/v1/grns', { q, status: 'POSTED', size: 20 }).pipe(
        map((page) =>
          page.items.map((g) => ({
            id: g.id,
            label: `${g.number} · ${g.vendorName}`,
            sub: g.receivedDate,
            data: g,
          })),
        ),
      ),
  };

  constructor() {
    if (this.id) {
      void this.doc.load(`purchase/v1/purchase-returns/${this.id}`);
    } else {
      const grnId = this.route.queryParamMap.get('grnId');
      if (grnId) {
        void this.pickGrn(grnId);
      }
    }
  }

  protected async pickGrn(grnId: string | null): Promise<void> {
    this.grn.set(null);
    this.items.set([]);
    if (!grnId) {
      return;
    }
    try {
      const grn = await firstValueFrom(this.doc.api.get<Grn>(`purchase/v1/grns/${grnId}`));
      this.grn.set(grn);
      const items: Returnable[] = [];
      for (const l of grn.lines) {
        if (l.units.length) {
          for (const u of l.units.filter((x) => !x.accepted && !x.returned)) {
            items.push({
              key: u.id,
              grnLineId: l.id,
              grnUnitId: u.id,
              label: `${l.sku} · ${u.lotNumber ?? '#' + u.seq}`,
              uom: l.stockUom,
              max: u.quantity,
              unitPrice: l.unitPrice,
              include: true,
              quantity: u.quantity,
            });
          }
        } else {
          const open = round3(l.rejectedQuantity - l.returnedQuantity);
          if (open > 0) {
            items.push({
              key: l.id,
              grnLineId: l.id,
              grnUnitId: null,
              label: `${l.sku} · ${l.productName}`,
              uom: l.stockUom,
              max: open,
              unitPrice: l.unitPrice,
              include: true,
              quantity: open,
            });
          }
        }
      }
      this.items.set(items);
    } catch (error: unknown) {
      this.doc.notify.error(error);
    }
  }

  protected value(): number {
    return round2(
      this.items().reduce(
        (sum, i) => sum + (i.include ? (toNumber(i.quantity) ?? 0) * i.unitPrice : 0),
        0,
      ),
    );
  }

  protected async save(): Promise<void> {
    const grn = this.grn();
    if (!grn) {
      return;
    }
    const body = {
      grnId: grn.id,
      reason: this.form.reason,
      taxAmount: this.form.taxAmount,
      lines: this.items()
        .filter((i) => i.include)
        .map((i) => ({
          grnLineId: i.grnLineId,
          grnUnitId: i.grnUnitId,
          quantity: i.grnUnitId ? null : i.quantity,
        })),
    };
    if (
      !(await this.doc.confirm(
        'Post return',
        'The goods leave stock and a debit note is raised on the vendor.',
      ))
    ) {
      return;
    }
    const created = await this.doc.run(
      () => this.doc.api.post<PurchaseReturn>('purchase/v1/purchase-returns', body),
      'Return posted and debit note raised.',
    );
    if (created) {
      void this.router.navigate(['/purchasing/returns', created.id], { replaceUrl: true });
    }
  }
}

function round3(value: number): number {
  return Math.round(value * 1000) / 1000;
}
