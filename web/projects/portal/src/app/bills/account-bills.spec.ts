import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideApiConfiguration } from 'api-client';
import { AccountBills } from './account-bills';

const BILL = {
  id: 'b1', bill_ref: 'EB-202611-0001', amount: '184500.00', currency: 'INR', bill_date: '2026-11-17',
  due_date: '2026-12-07', status: 'UNPAID', payable: true, fetched_at: '2026-11-27T09:30:00Z',
};

describe('AccountBills', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [AccountBills],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(), provideApiConfiguration('/api/v1')],
    });
    backend = TestBed.inject(HttpTestingController);
  });

  async function open(response: object) {
    const fixture = TestBed.createComponent(AccountBills);
    fixture.componentRef.setInput('id', 'acc-1');
    fixture.detectChanges();
    backend.expectOne('/api/v1/biller-accounts/acc-1/bills').flush(response);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows the amount in rupees with Indian grouping and the due date', async () => {
    const page = await open({ items: [BILL], biller_status: 'AVAILABLE', from_cache: true });

    expect(page.querySelector('.amount')!.textContent).toContain('₹1,84,500.00');
    expect(page.textContent).toContain('Due 7 Dec 2026');
    expect(page.textContent).toContain('Due');            // status as a word, not colour alone
    expect(page.querySelector('[role=status]')).toBeNull();
  });

  it('when the biller is down, still shows the saved bill with a calm explanation', async () => {
    const page = await open({ items: [BILL], biller_status: 'UNAVAILABLE', from_cache: false });

    expect(page.querySelector('[role=status]')!.textContent).toContain("couldn't reach your biller");
    expect(page.querySelector('.amount')!.textContent).toContain('₹1,84,500.00');
  });

  it('explains when the biller will not take payment for a bill', async () => {
    const page = await open({ items: [{ ...BILL, payable: false }], biller_status: 'AVAILABLE', from_cache: true });

    expect(page.textContent).toContain('not accepting online payment');
  });
});
