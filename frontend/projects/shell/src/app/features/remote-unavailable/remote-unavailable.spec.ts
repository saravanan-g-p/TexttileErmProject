import { TestBed } from '@angular/core/testing';
import { RemoteUnavailable } from './remote-unavailable';

describe('RemoteUnavailable', () => {
  it('names the module that failed and offers a retry', async () => {
    await TestBed.configureTestingModule({ imports: [RemoteUnavailable] }).compileComponents();
    const fixture = TestBed.createComponent(RemoteUnavailable);
    fixture.componentRef.setInput('moduleLabel', 'Point of sale');
    await fixture.whenStable();

    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('h1')?.textContent).toContain(
      'Point of sale is not available right now',
    );
    expect(element.querySelector('[role="alert"]')).not.toBeNull();
    expect(element.querySelector('button')?.textContent?.trim()).toBe('Try again');
  });
});
