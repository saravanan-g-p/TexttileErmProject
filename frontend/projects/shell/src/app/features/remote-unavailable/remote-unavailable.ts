import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Shown when a remote's bundle cannot be fetched, for example during a deploy or a network drop. */
@Component({
  selector: 'erp-remote-unavailable',
  templateUrl: './remote-unavailable.html',
  styleUrl: './remote-unavailable.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RemoteUnavailable {
  /** Bound from route data. */
  readonly moduleLabel = input('This module');

  protected reload(): void {
    window.location.reload();
  }
}
