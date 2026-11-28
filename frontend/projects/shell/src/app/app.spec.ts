import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { App } from './app';
import { FEDERATION_MANIFEST, RUNTIME_CONFIG } from './core/config/config-tokens';

describe('App shell', () => {
  async function render(manifest: Record<string, string>) {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter([]),
        { provide: RUNTIME_CONFIG, useValue: { apiBaseUrl: '/api', environmentName: 'Local' } },
        { provide: FEDERATION_MANIFEST, useValue: manifest },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows the environment name so staff can tell test from production', async () => {
    const element = await render({});
    expect(element.querySelector('[data-testid="environment"]')?.textContent?.trim()).toBe('Local');
  });

  it('lists a module in navigation only when its remote is deployed', async () => {
    const withPos = await render({ pos: '/remotes/pos/remoteEntry.json' });
    const links = Array.from(withPos.querySelectorAll('nav a')).map((a) => a.textContent?.trim());
    expect(links).toEqual(['Home', 'Point of sale']);
  });

  it('hides modules that are not in the manifest', async () => {
    const element = await render({});
    const links = Array.from(element.querySelectorAll('nav a')).map((a) => a.textContent?.trim());
    expect(links).toEqual(['Home']);
  });
});
