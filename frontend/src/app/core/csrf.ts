import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class Csrf {
  private readonly http = inject(HttpClient);

  async headers(): Promise<HttpHeaders> {
    const csrf = await firstValueFrom(this.http.get<{ headerName: string; token: string }>('/api/session/csrf'));
    return new HttpHeaders().set(csrf.headerName, csrf.token);
  }
}
