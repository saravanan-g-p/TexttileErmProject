import { TestBed } from '@angular/core/testing';
import { PosWorkspace } from './pos-workspace';

describe('PosWorkspace', () => {
  it('states that billing is not available instead of imitating it', async () => {
    await TestBed.configureTestingModule({ imports: [PosWorkspace] }).compileComponents();
    const fixture = TestBed.createComponent(PosWorkspace);
    await fixture.whenStable();

    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('h1')?.textContent).toBe('Point of sale');
    expect(element.querySelector('[role="status"]')?.textContent).toContain(
      'Billing is not available in this build',
    );
    expect(element.querySelector('input, form')).toBeNull();
  });
});
