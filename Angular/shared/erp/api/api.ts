import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, throwError } from 'rxjs';

/** Base path of every service API. Same origin as the app; the dev server and Tomcat route it. */
export const API_BASE = '/api';

/** The page shape every list endpoint returns. */
export interface Page<T> {
  readonly items: T[];
  readonly page: number;
  readonly size: number;
  readonly totalItems: number;
  readonly totalPages: number;
}

export interface FieldProblem {
  readonly field: string;
  readonly message: string;
}

/** A failed call as Problem Details (RFC 9457), with the stable error code the services send. */
export class ApiError extends Error {
  override readonly name = 'ApiError';

  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly fieldErrors: readonly FieldProblem[] = [],
  ) {
    super(message);
  }

  static from(error: unknown): ApiError {
    if (error instanceof ApiError) {
      return error;
    }
    if (error instanceof HttpErrorResponse) {
      const body = (
        typeof error.error === 'object' && error.error !== null ? error.error : {}
      ) as Record<string, unknown>;
      const fields = Array.isArray(body['errors']) ? (body['errors'] as FieldProblem[]) : [];
      const code = typeof body['code'] === 'string' ? body['code'] : `HTTP_${error.status}`;
      let message = typeof body['detail'] === 'string' ? body['detail'] : '';
      if (error.status === 0) {
        message = 'The server cannot be reached. Check that the services are running.';
      } else if (error.status === 403 && !message) {
        message = 'You do not have permission for this action.';
      } else if (error.status === 412 || code === 'VERSION_MISMATCH') {
        message = 'Someone else changed this record. Reload it and try again.';
      } else if (!message) {
        message = `The request failed (HTTP ${error.status}).`;
      }
      if (fields.length > 0) {
        message = `${message}: ${fields.map((f) => `${f.field} ${f.message}`).join('; ')}`;
      }
      return new ApiError(error.status, code, message, fields);
    }
    return new ApiError(0, 'CLIENT_ERROR', error instanceof Error ? error.message : String(error));
  }
}

export interface WriteOptions {
  /** The record version the change is based on; sent as If-Match for optimistic locking. */
  readonly version?: number;
  /** Sent as Idempotency-Key, so a retried click never posts the same document twice. */
  readonly idempotencyKey?: string;
}

type QueryValue = string | number | boolean | null | undefined;

/** Thin typed client over HttpClient: base path, query building, If-Match, Idempotency-Key, errors. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  get<T>(path: string, query?: Record<string, QueryValue>): Observable<T> {
    return this.http.get<T>(url(path), { params: params(query) }).pipe(catchError(fail));
  }

  text(path: string, query?: Record<string, QueryValue>): Observable<string> {
    return this.http
      .get(url(path), { params: params(query), responseType: 'text' })
      .pipe(catchError(fail));
  }

  post<T>(path: string, body?: unknown, options?: WriteOptions): Observable<T> {
    return this.http
      .post<T>(url(path), body ?? null, { headers: headers(options) })
      .pipe(catchError(fail));
  }

  put<T>(path: string, body: unknown, options?: WriteOptions): Observable<T> {
    return this.http.put<T>(url(path), body, { headers: headers(options) }).pipe(catchError(fail));
  }
}

function url(path: string): string {
  return `${API_BASE}/${path.replace(/^\/+/, '')}`;
}

function params(query?: Record<string, QueryValue>): HttpParams {
  let result = new HttpParams();
  for (const [key, value] of Object.entries(query ?? {})) {
    if (value !== null && value !== undefined && value !== '') {
      result = result.set(key, String(value));
    }
  }
  return result;
}

function headers(options?: WriteOptions): HttpHeaders {
  let result = new HttpHeaders();
  if (options?.version !== undefined) {
    result = result.set('If-Match', `"${options.version}"`);
  }
  if (options?.idempotencyKey) {
    result = result.set('Idempotency-Key', options.idempotencyKey);
  }
  return result;
}

function fail(error: unknown): Observable<never> {
  return throwError(() => ApiError.from(error));
}

/** A fresh Idempotency-Key for one user action. */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}
