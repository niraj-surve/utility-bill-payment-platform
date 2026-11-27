import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { Session } from 'api-client';
import { staffGuard } from './staff.guard';

function guardFor(role: string | null): boolean | UrlTree {
  TestBed.configureTestingModule({
    providers: [provideRouter([]), { provide: Session, useValue: { user: () => (role ? { id: 'u1', role } : null) } }],
  });
  return TestBed.runInInjectionContext(() =>
    staffGuard({} as ActivatedRouteSnapshot, { url: '/queue' } as RouterStateSnapshot),
  ) as boolean | UrlTree;
}

describe('staffGuard', () => {
  for (const role of ['OPERATOR', 'SUPERVISOR', 'BILLER_USER']) {
    it(`lets a ${role} in`, () => expect(guardFor(role)).toBe(true));
  }

  it('sends customers to sign in: they use the portal', () => {
    expect((guardFor('CUSTOMER') as UrlTree).toString()).toBe('/login?returnUrl=%2Fqueue');
  });

  it('sends signed-out visitors to sign in', () => {
    expect(guardFor(null) instanceof UrlTree).toBe(true);
  });
});
