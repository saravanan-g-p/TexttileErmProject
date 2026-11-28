import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * Entry screen of the POS remote. Billing, payments, returns and cash sessions are built in the POS
 * vertical slice on top of the inventory-sales APIs; until then this screen states plainly that billing
 * is not available, rather than imitating it.
 */
@Component({
  selector: 'pos-workspace',
  templateUrl: './pos-workspace.html',
  styleUrl: './pos-workspace.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PosWorkspace {}
