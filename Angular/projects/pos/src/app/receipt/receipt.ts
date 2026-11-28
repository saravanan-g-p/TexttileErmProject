import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ErpDateTimePipe, HumanizePipe, MoneyPipe, QtyPipe } from '@erp/shared';
import { Bill } from '../pos-api';

/**
 * Customer receipt for a bill, laid out for an 80 mm printer and for the screen.
 * [PENDING-P2] Not a tax invoice: tax lines and the invoice format wait for the approved GST rules.
 */
@Component({
  selector: 'pos-receipt',
  imports: [MoneyPipe, QtyPipe, ErpDateTimePipe, HumanizePipe],
  templateUrl: './receipt.html',
  styleUrl: './receipt.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Receipt {
  readonly bill = input.required<Bill>();
}
