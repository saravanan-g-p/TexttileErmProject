import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  forwardRef,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ControlValueAccessor, NG_VALUE_ACCESSOR } from '@angular/forms';
import { Observable, Subject, catchError, debounceTime, of, switchMap } from 'rxjs';

export interface LookupOption<T = unknown> {
  readonly id: string;
  readonly label: string;
  readonly sub?: string;
  readonly data?: T;
}

/** Where a lookup finds its options. */
export interface LookupSource<T = unknown> {
  search(query: string): Observable<LookupOption<T>[]>;
  /** Finds the option for a stored id, so an edit form shows a label, not a UUID. */
  resolve?(id: string): Observable<LookupOption<T> | null>;
}

let nextId = 0;

/**
 * Searchable select backed by an API (WAI-ARIA combobox). The form value is the option id; the full
 * option is emitted as {@link picked} for screens that need more than the id.
 */
@Component({
  selector: 'erp-lookup',
  templateUrl: './lookup.html',
  styleUrl: './lookup.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => Lookup), multi: true }],
  host: { '(document:click)': 'outside($event)' },
})
export class Lookup<T = unknown> implements ControlValueAccessor {
  readonly source = input.required<LookupSource<T>>();
  readonly placeholder = input('Search…');
  readonly inputId = input(`erp-lookup-${++nextId}`);
  readonly picked = output<LookupOption<T> | null>();

  protected readonly listId = `erp-lookup-list-${nextId}`;
  protected readonly text = signal('');
  protected readonly options = signal<LookupOption<T>[]>([]);
  protected readonly open = signal(false);
  protected readonly active = signal(-1);
  protected readonly disabled = signal(false);

  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly queries = new Subject<string>();
  private value: string | null = null;
  private onChange: (value: string | null) => void = () => undefined;
  private onTouched: () => void = () => undefined;

  constructor() {
    this.queries
      .pipe(
        debounceTime(200),
        switchMap((q) =>
          this.source()
            .search(q)
            .pipe(catchError(() => of([] as LookupOption<T>[]))),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((options) => {
        this.options.set(options);
        this.active.set(options.length ? 0 : -1);
      });
  }

  writeValue(value: string | null): void {
    this.value = value ?? null;
    if (!this.value) {
      this.text.set('');
      return;
    }
    const known = this.options().find((o) => o.id === this.value);
    if (known) {
      this.text.set(known.label);
      return;
    }
    const resolve = this.source().resolve;
    if (resolve) {
      const id = this.value;
      resolve.call(this.source(), id).subscribe((option) => {
        if (option && this.value === id) {
          this.text.set(option.label);
        }
      });
    }
  }

  registerOnChange(fn: (value: string | null) => void): void {
    this.onChange = fn;
  }

  registerOnTouched(fn: () => void): void {
    this.onTouched = fn;
  }

  setDisabledState(disabled: boolean): void {
    this.disabled.set(disabled);
  }

  protected typed(text: string): void {
    this.text.set(text);
    this.open.set(true);
    if (this.value !== null) {
      this.value = null;
      this.onChange(null);
      this.picked.emit(null);
    }
    this.queries.next(text.trim());
  }

  protected focus(): void {
    this.open.set(true);
    this.queries.next(this.value ? '' : this.text().trim());
  }

  protected key(event: KeyboardEvent): void {
    const count = this.options().length;
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      this.open.set(true);
      this.active.set(count ? (this.active() + 1) % count : -1);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      this.active.set(count ? (this.active() - 1 + count) % count : -1);
    } else if (event.key === 'Enter' && this.open() && this.active() >= 0) {
      event.preventDefault();
      this.choose(this.options()[this.active()]!);
    } else if (event.key === 'Escape') {
      this.open.set(false);
    }
  }

  protected choose(option: LookupOption<T>): void {
    this.value = option.id;
    this.text.set(option.label);
    this.open.set(false);
    this.onChange(option.id);
    this.onTouched();
    this.picked.emit(option);
  }

  protected blur(): void {
    this.onTouched();
  }

  protected outside(event: Event): void {
    if (!this.host.nativeElement.contains(event.target as Node)) {
      this.open.set(false);
    }
  }
}
