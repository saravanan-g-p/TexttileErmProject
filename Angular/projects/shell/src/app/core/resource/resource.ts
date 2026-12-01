import { Type } from '@angular/core';
import { Api, Column, LookupSource, Lookups } from '@erp/shared';
import { Observable } from 'rxjs';

export type FieldType =
  | 'text'
  | 'password'
  | 'number'
  | 'date'
  | 'textarea'
  | 'checkbox'
  | 'select'
  | 'lookup'
  | 'checklist';

export interface Choice {
  readonly value: string;
  readonly label: string;
  readonly group?: string;
}

/** One form field. {@link key} may be a dotted path such as address.city. */
export interface FieldDef {
  readonly key: string;
  readonly label: string;
  readonly type: FieldType;
  readonly required?: boolean;
  readonly options?: readonly Choice[];
  /** Options loaded from the API, for checklists such as roles or permissions. */
  readonly optionsFrom?: (api: Api) => Observable<Choice[]>;
  readonly lookup?: (lookups: Lookups) => LookupSource;
  /** Only on create; it cannot change afterwards (codes, usernames). */
  readonly createOnly?: boolean;
  /** Only on edit. */
  readonly editOnly?: boolean;
  /** Shown on edit but not editable and not sent (set at create). */
  readonly lockedOnEdit?: boolean;
  readonly hint?: string;
  readonly pattern?: string;
  readonly maxLength?: number;
  readonly min?: number;
  readonly max?: number;
  readonly defaultValue?: unknown;
  readonly uppercase?: boolean;
  readonly wide?: boolean;
}

export interface FilterDef {
  readonly key: string;
  readonly label: string;
  readonly type: 'search' | 'select' | 'lookup';
  readonly options?: readonly Choice[];
  readonly lookup?: (lookups: Lookups) => LookupSource;
}

/** An extra action on a record, such as unlock or reset password. */
export interface ActionDef {
  readonly label: string;
  /** Appended to the record path, e.g. ':unlock'. */
  readonly suffix: string;
  readonly permission: string;
  /** When set, the user types this before the call; the text goes in the body as {@link bodyKey}. */
  readonly prompt?: string;
  readonly bodyKey?: string;
  readonly sendVersion?: boolean;
  readonly visible?: (record: Record<string, unknown>) => boolean;
  readonly danger?: boolean;
}

/** Everything a master-data screen needs: the API path, list columns, form fields and rules. */
export interface ResourceDef {
  readonly title: string;
  readonly singular: string;
  readonly eyebrow: string;
  /** API path, e.g. master-data/v1/brands. */
  readonly api: string;
  /** App route of the list, e.g. /setup/brands. */
  readonly route: string;
  readonly columns: readonly Column<Record<string, unknown>>[];
  readonly filters?: readonly FilterDef[];
  readonly listQuery?: Readonly<Record<string, string | number | boolean>>;
  readonly fields: readonly FieldDef[];
  readonly managePermission: string;
  /** The record has :activate and :deactivate. */
  readonly activation?: boolean;
  readonly actions?: readonly ActionDef[];
  /** No create form (read-only lists such as units of measure). */
  readonly readOnly?: boolean;
  /** Shapes the request body when the API expects more than the form values. */
  readonly toBody?: (
    values: Record<string, unknown>,
    mode: 'create' | 'edit',
    record: Record<string, unknown> | null,
  ) => unknown;
  /** The API has no GET by id; the record is found in the list. */
  readonly findInList?: boolean;
  /** Extra panel below the form on edit, given the record id. */
  readonly panel?: () => Promise<Type<unknown>>;
}
