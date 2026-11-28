import { Injectable, inject, signal } from '@angular/core';
import { Api, Notify, WriteOptions } from '@erp/shared';
import { Observable, firstValueFrom } from 'rxjs';

/**
 * State and calls shared by every document screen (orders, receipts, transfers...): the loaded record, a
 * busy flag that blocks double clicks, and one way to run an action and show its outcome.
 */
@Injectable()
export class DocState<T extends { id: string; version?: number }> {
  readonly api = inject(Api);
  readonly notify = inject(Notify);
  readonly record = signal<T | null>(null);
  readonly busy = signal(false);

  options(extra?: WriteOptions): WriteOptions {
    const version = this.record()?.version;
    return { ...(version !== undefined ? { version } : {}), ...extra };
  }

  async load(path: string): Promise<T | null> {
    try {
      const record = await firstValueFrom(this.api.get<T>(path));
      this.record.set(record);
      return record;
    } catch (error: unknown) {
      this.notify.error(error);
      return null;
    }
  }

  /** Runs a call; on success stores the returned record and shows the message. */
  async run(call: () => Observable<T>, message: string): Promise<T | null> {
    if (this.busy()) {
      return null;
    }
    this.busy.set(true);
    try {
      const record = await firstValueFrom(call());
      this.record.set(record);
      this.notify.success(message);
      return record;
    } catch (error: unknown) {
      this.notify.error(error);
      return null;
    } finally {
      this.busy.set(false);
    }
  }

  /** Asks for a reason first; resolves to null when the user backs out. */
  async reason(title: string, label = 'Reason', danger = true): Promise<string | null> {
    return this.notify.confirm({ title, input: label, confirmLabel: title, danger });
  }

  async confirm(title: string, message?: string): Promise<boolean> {
    return (await this.notify.confirm({ title, message, confirmLabel: title })) !== null;
  }
}
