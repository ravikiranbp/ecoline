import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Staff } from './staff';
import { StaffApi, StaffUser } from './staff-api';

describe('Staff', () => {
  it('redirects to login after the current administrator is edited', async () => {
    const user: StaffUser = {
      id: 'me', email: 'admin@example.test', displayName: 'Admin', enabled: true, roles: ['ADMIN'],
    };
    const api = { update: vi.fn().mockResolvedValue(user) };
    TestBed.configureTestingModule({
      imports: [Staff],
      providers: [provideRouter([]), { provide: StaffApi, useValue: api }],
    });
    const fixture = TestBed.createComponent(Staff);
    const component = fixture.componentInstance;
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    component.current.set(user);
    component.edit(user);
    component.displayName = 'Updated';

    await component.save();

    expect(api.update).toHaveBeenCalledWith('me', {
      displayName: 'Updated', enabled: true, roles: ['ADMIN'], password: null,
    });
    expect(navigate).toHaveBeenCalledWith(['/admin/login'], { queryParams: { updated: '1' } });
  });
});
