import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { environment } from '../../../environments/environment';
import { ParticipanteDiretorio } from '../models/api.models';

@Injectable({ providedIn: 'root' })
export class ParticipantesService {
  private readonly http = inject(HttpClient);

  buscar(termo: string) {
    return this.http.get<ParticipanteDiretorio[]>(`${environment.apiUrl}/api/agendamento/participantes`, {
      params: new HttpParams().set('termo', termo),
    });
  }
}
