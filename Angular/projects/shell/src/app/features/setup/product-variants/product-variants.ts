import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Api, MoneyPipe, Notify, Session, StatusBadge } from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { P } from '../../../core/permissions';

interface Barcode {
  readonly code: string;
  readonly barcodeType: string;
  readonly active: boolean;
}

interface Variant {
  readonly id: string;
  readonly sku: string;
  readonly sizeCode: string | null;
  readonly colourCode: string | null;
  readonly mrp: number | null;
  readonly active: boolean;
  readonly version: number;
  readonly attributes: Record<string, string>;
  readonly barcodes: Barcode[];
}

/** Variants of a product (size and colour), their MRP and barcodes. Shown under the product form. */
@Component({
  selector: 'erp-product-variants',
  imports: [ReactiveFormsModule, MoneyPipe, StatusBadge],
  templateUrl: './product-variants.html',
  styleUrl: './product-variants.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProductVariants implements OnInit {
  readonly recordId = input.required<string>();

  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  protected readonly session = inject(Session);
  protected readonly canManage = this.session.has(P.CATALOG_PRODUCT_MANAGE);
  protected readonly canBarcode = this.session.has(P.CATALOG_BARCODE_MANAGE);
  protected readonly variants = signal<Variant[]>([]);
  protected readonly busy = signal(false);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    sku: ['', [Validators.required, Validators.pattern('[A-Z0-9][A-Z0-9.-]{0,39}')]],
    sizeCode: [''],
    colourCode: [''],
    mrp: [null as number | null],
  });

  ngOnInit(): void {
    void this.load();
  }

  protected async add(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    await this.run(
      this.api.post(`master-data/v1/products/${this.recordId()}/variants`, {
        sku: v.sku.trim().toUpperCase(),
        sizeCode: v.sizeCode.trim().toUpperCase() || null,
        colourCode: v.colourCode.trim().toUpperCase() || null,
        mrp: v.mrp,
        attributes: {},
      }),
      'Variant added.',
    );
    this.form.reset();
  }

  protected async setMrp(variant: Variant): Promise<void> {
    const text = await this.notify.confirm({
      title: `MRP of ${variant.sku}`,
      input: 'New MRP in rupees',
      confirmLabel: 'Save',
    });
    if (text === null) {
      return;
    }
    const mrp = Number(text);
    if (!Number.isFinite(mrp) || mrp <= 0) {
      this.notify.error(new Error('Enter a positive amount.'));
      return;
    }
    await this.run(
      this.api.put(
        `master-data/v1/variants/${variant.id}`,
        { mrp, attributes: variant.attributes ?? {} },
        { version: variant.version },
      ),
      'MRP updated.',
    );
  }

  protected async toggle(variant: Variant): Promise<void> {
    await this.run(
      this.api.post(
        `master-data/v1/variants/${variant.id}:${variant.active ? 'deactivate' : 'activate'}`,
        null,
        { version: variant.version },
      ),
      variant.active ? 'Variant deactivated.' : 'Variant activated.',
    );
  }

  protected async issueBarcode(variant: Variant): Promise<void> {
    await this.run(
      this.api.post(`master-data/v1/variants/${variant.id}/barcodes`, { barcodeType: 'VARIANT' }),
      'Barcode issued.',
    );
  }

  protected async vendorBarcode(variant: Variant): Promise<void> {
    const code = await this.notify.confirm({
      title: `Vendor barcode for ${variant.sku}`,
      input: 'Barcode printed on the item',
      confirmLabel: 'Add',
    });
    if (code) {
      await this.run(
        this.api.post(`master-data/v1/variants/${variant.id}/barcodes`, {
          barcodeType: 'VENDOR',
          code,
        }),
        'Barcode added.',
      );
    }
  }

  private async run(call: ReturnType<Api['post']>, message: string): Promise<void> {
    this.busy.set(true);
    try {
      await firstValueFrom(call);
      this.notify.success(message);
      await this.load();
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      const product = await firstValueFrom(
        this.api.get<{ variants: Variant[] }>(`master-data/v1/products/${this.recordId()}`),
      );
      this.variants.set(product.variants);
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }
}
