import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { humanize, toneOf } from '../format';

/** A status as a coloured pill. The colour follows the status, the text says it, so colour is never alone. */
@Component({
  selector: 'erp-status',
  templateUrl: './status-badge.html',
  styleUrl: './status-badge.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class StatusBadge {
  readonly value = input<string | boolean | null | undefined>();

  protected readonly code = computed(() => {
    const value = this.value();
    return typeof value === 'boolean' ? (value ? 'ACTIVE' : 'INACTIVE') : (value ?? '');
  });
  protected readonly label = computed(() => humanize(this.code()));
  protected readonly tone = computed(() => `erp-badge erp-badge-${toneOf(this.code())}`);
}
