/** Permission codes the counter screens check (platform PermissionCatalog). */
export const POS = {
  BILL_CREATE: 'pos.bill.create',
  DISCOUNT_OVERRIDE: 'pos.bill.discount-override',
  BILL_CANCEL: 'pos.bill.cancel',
  RETURN_CREATE: 'pos.return.create',
  DAY_CLOSE: 'pos.day.close',
  CUSTOMER_MANAGE: 'partner.customer.manage',
} as const;

export const SALES_API = 'inventory-sales/v1';

export interface PosVariant {
  readonly id: string;
  readonly sku: string;
  readonly sizeCode: string | null;
  readonly colourCode: string | null;
  readonly mrp: number | null;
  readonly productName: string;
  readonly trackingMode: 'NONE' | 'ROLL' | 'PIECE' | 'LOT';
  readonly stockUom: string;
  readonly saleable: boolean;
}

/** A scanned code resolved at the till: the item, today's price at this site and the stock on hand. */
export interface PosItem {
  readonly variant: PosVariant;
  readonly price: number | null;
  readonly onHand: number;
  readonly unit: { readonly unit: { readonly id: string; readonly label: string } } | null;
}

export interface BillLine {
  readonly id: string;
  readonly lineNo: number;
  readonly variantId: string;
  readonly sku: string;
  readonly description: string;
  readonly stockUom: string;
  readonly stockUnitId: string | null;
  readonly label: string | null;
  readonly quantity: number;
  readonly mrp: number | null;
  readonly listPrice: number;
  readonly unitPrice: number;
  readonly discountAmount: number;
  readonly netAmount: number;
  readonly returnedQuantity: number;
}

export interface Bill {
  readonly id: string;
  readonly number: string;
  readonly locationId: string;
  readonly locationCode: string;
  readonly businessDate: string;
  readonly customerId: string | null;
  readonly customerName: string | null;
  readonly customerPhone: string | null;
  readonly status: string;
  readonly grossAmount: number;
  readonly discountAmount: number;
  readonly roundOff: number;
  readonly total: number;
  readonly changeGiven: number;
  readonly overrideReason: string | null;
  readonly cancelReason: string | null;
  readonly createdAt: string;
  readonly version: number;
  readonly lines: BillLine[];
  readonly payments: { methodCode: string; amount: number; reference: string | null }[];
}

export interface PaymentMethod {
  readonly code: string;
  readonly name: string;
  readonly kind: 'CASH' | 'CARD' | 'UPI' | 'CREDIT_NOTE' | 'OTHER';
  readonly requiresReference: boolean;
  readonly sortOrder: number;
  readonly active: boolean;
}
