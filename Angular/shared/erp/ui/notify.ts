import { Injectable } from '@angular/core';
import { ApiError } from '../api/api';

export interface PromptOptions {
  readonly title: string;
  readonly message?: string;
  /** Label of a text the user must type, such as a cancel reason. Omit for a plain confirmation. */
  readonly input?: string;
  readonly confirmLabel?: string;
  readonly danger?: boolean;
}

/**
 * Toasts and confirmation dialogs, drawn with plain DOM and the native dialog element. It needs no host
 * component, so it works the same in the shell and inside a federated remote.
 */
@Injectable({ providedIn: 'root' })
export class Notify {
  success(message: string): void {
    this.toast(message, false);
  }

  error(error: unknown): void {
    this.toast(ApiError.from(error).message, true);
  }

  /** Resolves to the typed text (or '' without input) when confirmed, or null when dismissed. */
  confirm(options: PromptOptions): Promise<string | null> {
    return new Promise((resolve) => {
      const dialog = document.createElement('dialog');
      dialog.className = 'erp-dialog';
      dialog.setAttribute('aria-labelledby', 'erp-dialog-title');
      const form = document.createElement('form');
      form.method = 'dialog';
      form.className = 'erp-dialog-body';
      const title = document.createElement('h2');
      title.id = 'erp-dialog-title';
      title.className = 'erp-section-title';
      title.textContent = options.title;
      form.append(title);
      if (options.message) {
        const text = document.createElement('p');
        text.className = 'erp-muted';
        text.textContent = options.message;
        form.append(text);
      }
      let input: HTMLTextAreaElement | null = null;
      if (options.input) {
        const field = document.createElement('label');
        field.className = 'erp-field';
        const label = document.createElement('span');
        label.className = 'erp-label';
        label.textContent = options.input;
        input = document.createElement('textarea');
        input.className = 'erp-textarea';
        input.required = true;
        input.maxLength = 500;
        field.append(label, input);
        form.append(field);
      }
      const actions = document.createElement('div');
      actions.className = 'erp-actions';
      actions.style.justifyContent = 'flex-end';
      const cancel = document.createElement('button');
      cancel.type = 'button';
      cancel.className = 'erp-btn';
      cancel.textContent = 'Back';
      const ok = document.createElement('button');
      ok.type = 'submit';
      ok.className = options.danger ? 'erp-btn erp-btn-danger' : 'erp-btn erp-btn-primary';
      ok.textContent = options.confirmLabel ?? 'Confirm';
      actions.append(cancel, ok);
      form.append(actions);
      dialog.append(form);
      document.body.append(dialog);

      let result: string | null = null;
      cancel.addEventListener('click', () => dialog.close());
      form.addEventListener('submit', (event) => {
        const text = input?.value.trim() ?? '';
        if (input && !text) {
          event.preventDefault();
          input.focus();
          return;
        }
        result = text;
      });
      dialog.addEventListener('close', () => {
        dialog.remove();
        resolve(result);
      });
      dialog.showModal();
      (input ?? ok).focus();
    });
  }

  private toast(message: string, isError: boolean): void {
    let host = document.querySelector<HTMLElement>('.erp-toasts');
    if (!host) {
      host = document.createElement('div');
      host.className = 'erp-toasts';
      host.setAttribute('aria-live', 'polite');
      document.body.append(host);
    }
    const toast = document.createElement('div');
    toast.className = isError ? 'erp-toast erp-toast-error' : 'erp-toast';
    toast.setAttribute('role', isError ? 'alert' : 'status');
    toast.textContent = message;
    host.append(toast);
    setTimeout(() => toast.remove(), isError ? 8000 : 4000);
  }
}
