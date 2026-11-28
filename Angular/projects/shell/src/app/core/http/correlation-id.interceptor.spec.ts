import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CORRELATION_ID_HEADER, correlationIdInterceptor } from './correlation-id.interceptor';

describe('correlationIdInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([correlationIdInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('adds a fresh UUID to each request', () => {
    http.get('/api/master-data/v1/locations').subscribe();
    http.get('/api/master-data/v1/locations').subscribe();

    const [first, second] = backend.match('/api/master-data/v1/locations');
    const firstId = first?.request.headers.get(CORRELATION_ID_HEADER);
    const secondId = second?.request.headers.get(CORRELATION_ID_HEADER);
    expect(firstId).toMatch(/^[0-9a-f-]{36}$/);
    expect(secondId).toMatch(/^[0-9a-f-]{36}$/);
    expect(firstId).not.toBe(secondId);
    first?.flush([]);
    second?.flush([]);
  });

  it('keeps an id the caller already set', () => {
    http.get('/api/x', { headers: { [CORRELATION_ID_HEADER]: 'till-7:42' } }).subscribe();

    const request = backend.expectOne('/api/x');
    expect(request.request.headers.get(CORRELATION_ID_HEADER)).toBe('till-7:42');
    request.flush({});
  });
});
