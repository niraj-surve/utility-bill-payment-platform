import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { provideApiConfiguration } from 'api-client';
import { PayBill } from './pay-bill';

describe('PayBill', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [PayBill],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(), provideApiConfiguration('/api/v1')],
    });
    backend = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  async function open() {
    const fixture = TestBed.createComponent(PayBill);
    fixture.componentRef.setInput('billId', 'bill-1');
    fixture.detectChanges();
    backend.expectOne('/api/v1/bills/bill-1/quote')
      .flush({ bill_id: 'bill-1', amount: '1845.00', fee: '18.45', total: '1863.45', currency: 'INR' });
    await fixture.whenStable();
    return fixture;
  }

  it('shows the bill amount, the 1% fee and the total on the button', async () => {
    const page = (await open()).nativeElement as HTMLElement;

    expect(page.textContent).toContain('₹1,845.00');
    expect(page.textContent).toContain('₹18.45');
    expect(page.querySelector('button.pay')!.textContent).toContain('Pay ₹1,863.45');
  });

  it('reuses one idempotency key for every attempt, so a retry cannot pay twice', async () => {
    const fixture = await open();
    const page = fixture.nativeElement as HTMLElement;

    page.querySelector<HTMLButtonElement>('button.pay')!.click();
    const first = backend.expectOne('/api/v1/payments');
    fixture.detectChanges();
    expect(page.querySelector<HTMLButtonElement>('button.pay')!.disabled).toBe(true);   // no double submit
    first.flush({ code: 'NETWORK' }, { status: 502, statusText: 'Bad Gateway' });
    await fixture.whenStable();

    page.querySelector<HTMLButtonElement>('button.pay')!.click();
    const second = backend.expectOne('/api/v1/payments');

    expect(second.request.headers.get('Idempotency-Key')).toBe(first.request.headers.get('Idempotency-Key'));
    expect(second.request.body).toEqual({ bill_id: 'bill-1', amount: '1845.00' });
    second.flush({});
  });
});
