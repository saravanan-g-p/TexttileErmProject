import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { storeTestSession } from '../../../../../shared/erp/testing/session-fixture';
import { PosWorkspace } from './pos-workspace';

describe('PosWorkspace', () => {
  async function render(permissions: string[], locationId: string | null) {
    storeTestSession(permissions, locationId);
    await TestBed.configureTestingModule({
      imports: [PosWorkspace],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();
    const fixture = TestBed.createComponent(PosWorkspace);
    TestBed.inject(HttpTestingController)
      .expectOne((r) => r.url.endsWith('/master-data/v1/locations'))
      .flush({ items: [], page: 0, size: 200, totalItems: 0, totalPages: 0 });
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows only the tabs the cashier may use', async () => {
    const element = await render(['pos.bill.create'], 'site-1');
    const tabs = Array.from(element.querySelectorAll('nav a')).map((a) => a.textContent?.trim());
    expect(tabs).toEqual(['New bill', 'Bills', 'Day close']);
  });

  it('asks for the site before billing', async () => {
    const element = await render(['pos.bill.create'], null);
    expect(element.querySelector('[role="status"]')?.textContent).toContain('Choose the site');
    expect(element.querySelector('router-outlet')).toBeNull();
  });
});
