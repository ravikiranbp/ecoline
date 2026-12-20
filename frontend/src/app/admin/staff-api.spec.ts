import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { StaffApi } from './staff-api';

describe('StaffApi', () => {
  let api: StaffApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(StaffApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('obtains a fresh CSRF token for a staff update', async () => {
    const result = api.update('staff-1', {
      displayName: 'Name', enabled: true, roles: ['MANAGER'], password: null,
    });
    http.expectOne('/api/session/csrf').flush({ headerName: 'X-CSRF-TOKEN', token: 'token-1' });
    const request = await vi.waitFor(() => http.expectOne('/api/admin/users/staff-1'));
    expect(request.request.method).toBe('PUT');
    expect(request.request.headers.get('X-CSRF-TOKEN')).toBe('token-1');
    request.flush({ id: 'staff-1', email: 'staff@example.test', displayName: 'Name',
      enabled: true, roles: ['MANAGER'] });
    expect((await result).displayName).toBe('Name');
  });

  it('submits form-encoded credentials with a CSRF token', async () => {
    const result = api.login('staff@example.test', 'password&value');
    http.expectOne('/api/session/csrf').flush({ headerName: 'X-CSRF-TOKEN', token: 'token-2' });
    const request = await vi.waitFor(() => http.expectOne('/api/admin/session'));
    expect(request.request.headers.get('X-CSRF-TOKEN')).toBe('token-2');
    expect(request.request.body).toContain('password=password%26value');
    request.flush('', { status: 204, statusText: 'No Content' });
    await result;
  });
});
