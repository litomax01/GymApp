import { Component, OnInit, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Observable } from 'rxjs';

import { ApiService } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { applyFieldErrors, controlError, errorMessage } from '../../core/errors';
import { Role, StaffUser } from '../../core/models';
import { ToastService } from '../../core/toast.service';

type Mode = 'closed' | 'create' | 'edit' | 'password';

@Component({
  selector: 'app-users',
  imports: [ReactiveFormsModule],
  template: `
    <div class="page">
      <div class="page-head">
        <div><h1>Usuarios</h1><p>Cuentas del personal. Una cuenta desactivada no puede entrar, pero conserva su historial.</p></div>
        @if (mode() === 'closed') { <button class="btn" type="button" (click)="open('create', null)">Nuevo usuario</button> }
      </div>

      @if (mode() !== 'closed') {
        <form class="panel form" [formGroup]="form" (ngSubmit)="save()" novalidate style="margin-bottom:1.5rem">
          @if (formError()) { <div class="alert-box field wide" role="alert">{{ formError() }}</div> }
          @if (mode() === 'password') {
            <p class="field wide">Nueva contraseña para <strong>{{ target()?.fullName }}</strong>. Comunícasela en persona: no se envía por correo.</p>
          }
          @if (mode() !== 'password') {
            <div class="field"><label for="fullName">Nombre completo</label>
              <input id="fullName" formControlName="fullName" autocomplete="off" [attr.aria-invalid]="!!err('fullName')" />
              @if (err('fullName'); as e) { <span class="error">{{ e }}</span> }</div>
            <div class="field"><label for="role">Rol</label>
              <select id="role" formControlName="role">
                <option value="RECEPTION">Recepción</option>
                <option value="ADMIN">Administración</option>
              </select></div>
          }
          @if (mode() === 'create') {
            <div class="field"><label for="email">Email</label>
              <input id="email" type="email" formControlName="email" autocomplete="off" [attr.aria-invalid]="!!err('email')" />
              @if (err('email'); as e) { <span class="error">{{ e }}</span> }</div>
          }
          @if (mode() !== 'edit') {
            <div class="field"><label for="password">Contraseña (mínimo 8 caracteres)</label>
              <input id="password" type="password" formControlName="password" autocomplete="new-password" [attr.aria-invalid]="!!err('password')" />
              @if (err('password'); as e) { <span class="error">{{ e }}</span> }</div>
          }
          <div class="form-actions">
            <button class="btn" type="submit" [disabled]="saving()">{{ saving() ? 'Guardando…' : 'Guardar' }}</button>
            <button class="btn btn-quiet" type="button" (click)="close()">Cancelar</button>
          </div>
        </form>
      }

      @if (loading()) {
        <div class="skeleton" style="height:8rem" role="status" aria-label="Cargando usuarios"></div>
      } @else if (error()) {
        <div class="alert-box" role="alert"><span>{{ error() }}</span><button class="btn btn-quiet btn-small" type="button" (click)="load()">Reintentar</button></div>
      } @else {
        <div class="table-wrap">
          <table>
            <caption class="sr-only">Usuarios del personal</caption>
            <thead><tr><th>Nombre</th><th>Email</th><th>Rol</th><th>Estado</th><th class="right">Acciones</th></tr></thead>
            <tbody>
              @for (u of users(); track u.id) {
                <tr>
                  <td><strong>{{ u.fullName }}</strong>@if (u.id === auth.user()?.id) { <span class="badge badge-idle" style="margin-left:.5rem">Tú</span> }</td>
                  <td>{{ u.email }}</td>
                  <td>{{ u.role === 'ADMIN' ? 'Administración' : 'Recepción' }}</td>
                  <td><span class="badge" [class.badge-go]="u.active" [class.badge-idle]="!u.active">{{ u.active ? 'Activo' : 'Desactivado' }}</span></td>
                  <td class="right actions" style="justify-content:flex-end">
                    <button class="btn btn-quiet btn-small" type="button" (click)="open('edit', u)">Editar</button>
                    <button class="btn btn-quiet btn-small" type="button" (click)="open('password', u)">Contraseña</button>
                    @if (u.id !== auth.user()?.id) {
                      <button class="btn btn-quiet btn-small" type="button" (click)="toggle(u)">{{ u.active ? 'Desactivar' : 'Reactivar' }}</button>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </div>
  `,
})
export class Users implements OnInit {
  protected readonly auth = inject(AuthService);
  private readonly api = inject(ApiService);
  private readonly toast = inject(ToastService);

  protected readonly users = signal<StaffUser[]>([]);
  protected readonly loading = signal(true);
  protected readonly error = signal<string | null>(null);
  protected readonly mode = signal<Mode>('closed');
  protected readonly target = signal<StaffUser | null>(null);
  protected readonly saving = signal(false);
  protected readonly formError = signal<string | null>(null);

  protected readonly form = inject(FormBuilder).nonNullable.group({
    fullName: ['', [Validators.required, Validators.maxLength(120)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(160)]],
    role: ['RECEPTION' as Role, [Validators.required]],
    password: ['', [Validators.required, Validators.minLength(8), Validators.maxLength(100)]],
  });

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.listUsers().subscribe({
      next: (u) => { this.users.set(u); this.loading.set(false); },
      error: (e: unknown) => { this.error.set(errorMessage(e)); this.loading.set(false); },
    });
  }

  protected err(name: string): string | null {
    return controlError(this.form, name);
  }

  protected open(mode: Exclude<Mode, 'closed'>, u: StaffUser | null): void {
    this.target.set(u);
    this.formError.set(null);
    this.form.reset({ fullName: u?.fullName ?? '', email: u?.email ?? '', role: u?.role ?? 'RECEPTION', password: '' });
    // Solo se validan los campos visibles en cada modo.
    const on = (names: string[]) => Object.keys(this.form.controls).forEach((k) =>
      names.includes(k) ? this.form.get(k)!.enable() : this.form.get(k)!.disable());
    on(mode === 'create' ? ['fullName', 'email', 'role', 'password'] : mode === 'edit' ? ['fullName', 'role'] : ['password']);
    this.mode.set(mode);
  }

  protected close(): void {
    this.mode.set('closed');
    this.target.set(null);
  }

  protected save(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.saving()) return;
    const v = this.form.getRawValue();
    const t = this.target();
    const mode = this.mode();
    const req: Observable<unknown> | null =
      mode === 'create' ? this.api.createUser({ email: v.email.trim(), fullName: v.fullName.trim(), role: v.role, password: v.password })
      : mode === 'edit' && t ? this.api.updateUser(t.id, { fullName: v.fullName.trim(), role: v.role })
      : t ? this.api.resetUserPassword(t.id, v.password)
      : null;
    if (!req) return;
    this.saving.set(true);
    this.formError.set(null);
    req.subscribe({
      next: () => {
        this.saving.set(false);
        this.close();
        this.toast.ok(mode === 'create' ? 'Usuario creado' : mode === 'edit' ? 'Usuario actualizado' : 'Contraseña restablecida');
        this.load();
      },
      error: (e: unknown) => { this.saving.set(false); if (!applyFieldErrors(e, this.form)) this.formError.set(errorMessage(e)); },
    });
  }

  protected toggle(u: StaffUser): void {
    this.api.setUserActive(u.id, !u.active).subscribe({
      next: () => { this.toast.ok(u.active ? 'Usuario desactivado' : 'Usuario reactivado'); this.load(); },
      error: (e: unknown) => this.toast.error(errorMessage(e)),
    });
  }
}
