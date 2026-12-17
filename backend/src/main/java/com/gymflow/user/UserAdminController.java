package com.gymflow.user;

import java.time.Instant;
import java.util.List;

import com.gymflow.common.BusinessRuleException;
import com.gymflow.common.NotFoundException;
import com.gymflow.security.CurrentUser;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Gestión de cuentas del personal (solo ADMIN). Reglas: no se puede desactivar ni quitar el rol
 * de administrador a uno mismo, y siempre debe quedar al menos un administrador activo.
 */
@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
@Transactional
class UserAdminController {

    private final AppUserRepository repo;
    private final PasswordEncoder encoder;

    UserAdminController(AppUserRepository repo, PasswordEncoder encoder) {
        this.repo = repo;
        this.encoder = encoder;
    }

    record CreateUserRequest(
            @NotBlank @Email @Size(max = 160) String email,
            @NotBlank @Size(max = 120) String fullName,
            @NotNull Role role,
            @NotBlank @Size(min = 8, max = 100) String password) {}

    record UpdateUserRequest(@NotBlank @Size(max = 120) String fullName, @NotNull Role role) {}

    record PasswordRequest(@NotBlank @Size(min = 8, max = 100) String password) {}

    record UserResponse(Long id, String email, String fullName, String role, boolean active, Instant createdAt) {
        static UserResponse of(AppUser u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getFullName(), u.getRole().name(), u.isActive(), u.getCreatedAt());
        }
    }

    @GetMapping
    @Transactional(readOnly = true)
    List<UserResponse> list() {
        return repo.findAllByOrderByFullNameAsc().stream().map(UserResponse::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse create(@Valid @RequestBody CreateUserRequest req) {
        String email = req.email().trim();
        if (repo.findByEmailIgnoreCase(email).isPresent()) {
            throw new BusinessRuleException("DUPLICATE_USER", "Ya existe un usuario con el email " + email);
        }
        var user = new AppUser(email, encoder.encode(req.password()), req.fullName().trim(), req.role());
        return UserResponse.of(repo.save(user));
    }

    @PutMapping("/{id}")
    UserResponse update(@PathVariable long id, @Valid @RequestBody UpdateUserRequest req) {
        AppUser u = find(id);
        if (u.getRole() == Role.ADMIN && req.role() != Role.ADMIN) {
            if (id == CurrentUser.id()) {
                throw new BusinessRuleException("SELF_CHANGE", "No puedes quitarte a ti mismo el rol de administrador");
            }
            requireAnotherActiveAdmin(u);
        }
        u.setFullName(req.fullName().trim());
        u.setRole(req.role());
        return UserResponse.of(u);
    }

    @PatchMapping("/{id}/active/{value}")
    UserResponse setActive(@PathVariable long id, @PathVariable boolean value) {
        AppUser u = find(id);
        if (!value) {
            if (id == CurrentUser.id()) {
                throw new BusinessRuleException("SELF_CHANGE", "No puedes desactivar tu propia cuenta");
            }
            if (u.getRole() == Role.ADMIN) requireAnotherActiveAdmin(u);
        }
        u.setActive(value);
        return UserResponse.of(u);
    }

    /** Restablece la contraseña (el administrador la comunica a la persona; no se envía por correo). */
    @PutMapping("/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@PathVariable long id, @Valid @RequestBody PasswordRequest req) {
        find(id).setPasswordHash(encoder.encode(req.password()));
    }

    private void requireAnotherActiveAdmin(AppUser target) {
        if (target.isActive() && repo.countByRoleAndActiveTrue(Role.ADMIN) <= 1) {
            throw new BusinessRuleException("LAST_ADMIN", "Debe quedar al menos un administrador activo");
        }
    }

    private AppUser find(long id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("Usuario", id));
    }
}
