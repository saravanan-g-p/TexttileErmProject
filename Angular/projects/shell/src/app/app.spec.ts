import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { storeTestSession } from '../../../../shared/erp/testing/session-fixture';
import { FEDERATION_MANIFEST, RUNTIME_CONFIG } from './core/config/config-tokens';
import { Layout } from './layout/layout';

describe('Signed-in layout', () => {
  async function render(permissions: string[], manifest: Record<string, string>) {
    storeTestSession(permissions);
    await TestBed.configureTestingModule({
      imports: [Layout],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: RUNTIME_CONFIG, useValue: { apiBaseUrl: '/api', environmentName: 'Local' } },
        { provide: FEDERATION_MANIFEST, useValue: manifest },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(Layout);
    TestBed.inject(HttpTestingController)
      .expectOne((r) => r.url.endsWith('/master-data/v1/locations'))
      .flush({ items: [], page: 0, size: 200, totalItems: 0, totalPages: 0 });
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  const links = (element: HTMLElement) =>
    Array.from(element.querySelectorAll('nav.sidenav a')).map((a) => a.textContent?.trim());

  it('shows the environment name so staff can tell test from production', async () => {
    const element = await render([], {});
    expect(element.querySelector('[data-testid="environment"]')?.textContent?.trim()).toBe('Local');
  });

  it('lists only the screens the user may open', async () => {
    const element = await render(['purchase.order.manage'], {});
    expect(links(element)).toContain('Purchase orders');
    expect(links(element)).not.toContain('Stock on hand');
    expect(links(element)).not.toContain('Vendor balances');
  });

  it('lists the point of sale only when its remote is deployed', async () => {
    expect(links(await render(['pos.bill.create'], {}))).not.toContain('Point of sale');
    TestBed.resetTestingModule();
    expect(
      links(await render(['pos.bill.create'], { pos: '/remotes/pos/remoteEntry.json' })),
    ).toContain('Point of sale');
  });
});
