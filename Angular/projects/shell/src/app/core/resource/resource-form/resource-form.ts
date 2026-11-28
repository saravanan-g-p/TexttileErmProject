import { NgComponentOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, Type, computed, inject, signal } from '@angular/core';
import {
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidatorFn,
  Validators,
} from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, Lookup, LookupSource, Lookups, Notify, Session, StatusBadge } from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { ActionDef, Choice, FieldDef, ResourceDef } from '../resource';

type Values = Record<string, unknown>;

/**
 * Generic create and edit form for a {@link ResourceDef}. Saves with If-Match, so two people editing the
 * same record cannot overwrite each other; activation and extra actions follow the same rule.
 */
@Component({
  selector: 'erp-resource-form',
  imports: [ReactiveFormsModule, RouterLink, Lookup, StatusBadge, NgComponentOutlet],
  templateUrl: './resource-form.html',
  styleUrl: './resource-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ResourceForm {
  private readonly route = inject(ActivatedRoute);
  protected readonly def = this.route.snapshot.data['def'] as ResourceDef;
  protected readonly session = inject(Session);
  private readonly api = inject(Api);
  private readonly lookups = inject(Lookups);
  private readonly router = inject(Router);
  private readonly notify = inject(Notify);

  protected readonly id = this.route.snapshot.paramMap.get('id');
  protected readonly creating = this.id === null || this.id === 'new';
  protected readonly record = signal<Values | null>(null);
  protected readonly busy = signal(false);
  protected readonly canManage = computed(() => this.session.has(this.def.managePermission));
  protected readonly fields = this.def.fields.filter((f) =>
    this.creating ? !f.editOnly : !f.createOnly,
  );
  protected readonly sources = new Map<string, LookupSource>();
  protected readonly choices = new Map<string, ReturnType<typeof signal<Choice[]>>>();
  protected readonly form = new FormGroup<Record<string, FormControl>>({});
  protected readonly panel = signal<Type<unknown> | null>(null);

  constructor() {
    for (const field of this.fields) {
      const locked = !this.creating && field.lockedOnEdit;
      this.form.addControl(
        control(field),
        new FormControl(
          { value: initial(field), disabled: locked },
          validators(field, this.creating),
        ),
      );
      if (field.lookup) {
        this.sources.set(field.key, field.lookup(this.lookups));
      }
      if (field.optionsFrom) {
        const options = signal<Choice[]>([]);
        this.choices.set(field.key, options);
        field.optionsFrom(this.api).subscribe({
          next: (list) => options.set(list),
          error: (e: unknown) => this.notify.error(e),
        });
      }
    }
    if (!this.creating) {
      void this.load();
      if (this.def.panel) {
        void this.def.panel().then((component) => this.panel.set(component));
      }
    }
    if (!this.canManage()) {
      this.form.disable();
    }
  }

  protected controlName(field: FieldDef): string {
    return control(field);
  }

  protected optionsOf(field: FieldDef): readonly Choice[] {
    return this.choices.get(field.key)?.() ?? field.options ?? [];
  }

  protected groupsOf(field: FieldDef): string[] {
    return [...new Set(this.optionsOf(field).map((o) => o.group ?? ''))];
  }

  protected checked(field: FieldDef, value: string): boolean {
    const current = this.form.controls[control(field)]?.value;
    return Array.isArray(current) && current.includes(value);
  }

  protected toggle(field: FieldDef, value: string, on: boolean): void {
    const ctrl = this.form.controls[control(field)]!;
    const current: string[] = Array.isArray(ctrl.value) ? [...ctrl.value] : [];
    ctrl.setValue(on ? [...new Set([...current, value])] : current.filter((v) => v !== value));
    ctrl.markAsDirty();
  }

  protected invalid(field: FieldDef): boolean {
    const ctrl = this.form.controls[control(field)];
    return !!ctrl && ctrl.invalid && ctrl.touched;
  }

  protected async save(): Promise<void> {
    if (this.form.invalid || this.busy()) {
      this.form.markAllAsTouched();
      this.notify.error(new Error('Fill in the highlighted fields.'));
      return;
    }
    const values: Values = {};
    for (const field of this.fields) {
      if (!this.creating && field.lockedOnEdit) {
        continue;
      }
      setPath(values, field.key, clean(field, this.form.controls[control(field)]!.value));
    }
    const mode = this.creating ? 'create' : 'edit';
    const body = this.def.toBody ? this.def.toBody(values, mode, this.record()) : values;
    this.busy.set(true);
    try {
      if (this.creating) {
        const created = await firstValueFrom(this.api.post<Values>(this.def.api, body));
        this.notify.success(`${capital(this.def.singular)} created.`);
        void this.router.navigate([this.def.route, created['id']], { replaceUrl: true });
      } else {
        const updated = await firstValueFrom(
          this.api.put<Values>(`${this.def.api}/${this.id}`, body, { version: this.version() }),
        );
        this.apply(updated);
        this.notify.success('Saved.');
      }
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  protected async setActive(active: boolean): Promise<void> {
    if (!active) {
      const ok = await this.notify.confirm({
        title: `Deactivate this ${this.def.singular}?`,
        message: 'It stays in history but can no longer be chosen in new documents.',
        confirmLabel: 'Deactivate',
        danger: true,
      });
      if (ok === null) {
        return;
      }
    }
    await this.call(
      `${this.def.api}/${this.id}:${active ? 'activate' : 'deactivate'}`,
      undefined,
      true,
    );
  }

  protected async run(action: ActionDef): Promise<void> {
    let body: Values | undefined;
    if (action.prompt) {
      const text = await this.notify.confirm({
        title: action.label,
        input: action.prompt,
        confirmLabel: action.label,
        danger: action.danger,
      });
      if (text === null) {
        return;
      }
      body = { [action.bodyKey ?? 'reason']: text };
    } else {
      const ok = await this.notify.confirm({
        title: `${action.label}?`,
        confirmLabel: action.label,
        danger: action.danger,
      });
      if (ok === null) {
        return;
      }
    }
    await this.call(`${this.def.api}/${this.id}${action.suffix}`, body, action.sendVersion ?? true);
  }

  protected visible(action: ActionDef): boolean {
    const record = this.record();
    return (
      !!record && this.session.has(action.permission) && (!action.visible || action.visible(record))
    );
  }

  private async call(path: string, body: unknown, withVersion: boolean): Promise<void> {
    this.busy.set(true);
    try {
      const result = await firstValueFrom(
        this.api.post<Values>(path, body, withVersion ? { version: this.version() } : undefined),
      );
      this.apply(result);
      this.notify.success('Done.');
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      if (this.def.findInList) {
        const list = await firstValueFrom(
          this.api.get<Values[] | { items: Values[] }>(this.def.api, { size: 200 }),
        );
        const rows = Array.isArray(list) ? list : list.items;
        const found = rows.find((row) => row['id'] === this.id);
        if (!found) {
          throw new Error(`No ${this.def.singular} ${this.id}`);
        }
        this.apply(found);
      } else {
        this.apply(await firstValueFrom(this.api.get<Values>(`${this.def.api}/${this.id}`)));
      }
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  private apply(record: Values): void {
    this.record.set(record);
    for (const field of this.fields) {
      const value = getPath(record, field.key);
      this.form.controls[control(field)]?.setValue(
        field.type === 'password' ? '' : (value ?? initial(field)),
        { emitEvent: false },
      );
    }
    this.form.markAsPristine();
  }

  private version(): number | undefined {
    const version = this.record()?.['version'];
    return typeof version === 'number' ? version : undefined;
  }
}

function control(field: FieldDef): string {
  return field.key.replace(/\./g, '__');
}

function initial(field: FieldDef): unknown {
  if (field.defaultValue !== undefined) {
    return field.defaultValue;
  }
  if (field.type === 'checkbox') {
    return false;
  }
  return field.type === 'checklist' ? [] : null;
}

function validators(field: FieldDef, creating: boolean): ValidatorFn[] {
  const list: ValidatorFn[] = [];
  if (field.required && (field.type !== 'password' || creating)) {
    list.push(field.type === 'checkbox' ? Validators.nullValidator : Validators.required);
  }
  if (field.pattern) {
    list.push(Validators.pattern(field.pattern));
  }
  if (field.maxLength) {
    list.push(Validators.maxLength(field.maxLength));
  }
  if (field.min !== undefined) {
    list.push(Validators.min(field.min));
  }
  if (field.max !== undefined) {
    list.push(Validators.max(field.max));
  }
  return list;
}

function clean(field: FieldDef, value: unknown): unknown {
  if (field.type === 'checkbox') {
    return !!value;
  }
  if (field.type === 'checklist') {
    return Array.isArray(value) ? value : [];
  }
  if (value === '' || value === undefined) {
    return null;
  }
  if (field.type === 'number' && value !== null) {
    return Number(value);
  }
  if (typeof value === 'string') {
    const text = value.trim();
    return field.uppercase ? text.toUpperCase() : text || null;
  }
  return value;
}

function getPath(record: Values, path: string): unknown {
  return path
    .split('.')
    .reduce<unknown>(
      (value, key) => (value && typeof value === 'object' ? (value as Values)[key] : undefined),
      record,
    );
}

function setPath(target: Values, path: string, value: unknown): void {
  const keys = path.split('.');
  let node = target;
  for (const key of keys.slice(0, -1)) {
    node[key] = (node[key] as Values | undefined) ?? {};
    node = node[key] as Values;
  }
  node[keys[keys.length - 1]!] = value;
}

function capital(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1);
}
