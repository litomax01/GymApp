package com.gymflow.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gymflow.support.PostgresIntegrationTest;
import com.gymflow.support.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

class UserAdminApiTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired TestAuth auth;
    @Autowired AppUserRepository users;

    String admin;
    String reception;
    long adminId;

    @BeforeEach
    void setUp() {
        admin = auth.bearer("useradmin@gymflow.test", Role.ADMIN);
        reception = auth.bearer("userrecep@gymflow.test", Role.RECEPTION);
        adminId = users.findByEmailIgnoreCase("useradmin@gymflow.test").orElseThrow().getId();
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String token, String json)
            throws Exception {
        var r = req.header(HttpHeaders.AUTHORIZATION, token);
        if (json != null) r = r.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(r);
    }

    private static String newUser(String email, String role) {
        return """
                {"email":"%s","fullName":"Persona Nueva","role":"%s","password":"Clave12345"}""".formatted(email, role);
    }

    private long create(String email, String role) throws Exception {
        String json = send(post("/api/users"), admin, newUser(email, role)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(json, "$.id")).longValue();
    }

    @Test
    void recepcionNoPuedeListarNiCrearUsuarios() throws Exception {
        send(get("/api/users"), reception, null).andExpect(status().isForbidden());
        send(post("/api/users"), reception, newUser("x1@gymflow.test", "RECEPTION")).andExpect(status().isForbidden());
    }

    @Test
    void adminCreaUsuarioQuePuedeIniciarSesionYNuncaSeExponeElHash() throws Exception {
        send(post("/api/users"), admin, newUser("nuevo1@gymflow.test", "RECEPTION"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("RECEPTION"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"NUEVO1@gymflow.test\",\"password\":\"Clave12345\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void emailDuplicadoDa409ContraseniaCortaDa400() throws Exception {
        create("dup1@gymflow.test", "RECEPTION");
        send(post("/api/users"), admin, newUser("DUP1@gymflow.test", "RECEPTION"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_USER"));
        send(post("/api/users"), admin, """
                {"email":"corta@gymflow.test","fullName":"Corta","role":"RECEPTION","password":"123"}""")
                .andExpect(status().isBadRequest());
    }

    @Test
    void cuentaDesactivadaNoPuedeEntrarYSePuedeReactivar() throws Exception {
        long id = create("baja1@gymflow.test", "RECEPTION");
        send(patch("/api/users/" + id + "/active/false"), admin, null).andExpect(jsonPath("$.active").value(false));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"baja1@gymflow.test\",\"password\":\"Clave12345\"}"))
                .andExpect(status().isUnauthorized());
        send(patch("/api/users/" + id + "/active/true"), admin, null).andExpect(jsonPath("$.active").value(true));
    }

    @Test
    void restablecerContraseniaCambiaLaClave() throws Exception {
        long id = create("clave1@gymflow.test", "RECEPTION");
        send(put("/api/users/" + id + "/password"), admin, "{\"password\":\"OtraClave999\"}").andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"clave1@gymflow.test\",\"password\":\"OtraClave999\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"clave1@gymflow.test\",\"password\":\"Clave12345\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void noPuedesDesactivarteNiQuitarteElRolDeAdmin() throws Exception {
        send(patch("/api/users/" + adminId + "/active/false"), admin, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_CHANGE"));
        send(put("/api/users/" + adminId), admin, "{\"fullName\":\"Yo\",\"role\":\"RECEPTION\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_CHANGE"));
    }

    @Test
    void siempreQuedaUnAdminActivo() throws Exception {
        // La base se comparte con otros tests: se deja como único admin activo al de este test y se restaura al final.
        var apagados = users.findAll().stream()
                .filter(u -> u.getRole() == Role.ADMIN && u.isActive() && !u.getId().equals(adminId))
                .toList();
        apagados.forEach(u -> { u.setActive(false); users.save(u); });
        try {
            long otro = create("otroadmin@gymflow.test", "ADMIN");
            // Con 2 admins activos se puede degradar al otro...
            send(put("/api/users/" + otro), admin, "{\"fullName\":\"Otro\",\"role\":\"RECEPTION\"}").andExpect(status().isOk());
            // ...pero con uno solo activo, otro admin (token ya emitido) no puede desactivarlo:
            long tercero = create("tercer@gymflow.test", "ADMIN");
            String tokenTercero = auth.bearer("tercer@gymflow.test", Role.ADMIN);
            send(patch("/api/users/" + tercero + "/active/false"), admin, null).andExpect(status().isOk());
            send(patch("/api/users/" + adminId + "/active/false"), tokenTercero, null)
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        } finally {
            apagados.forEach(u -> { u.setActive(true); users.save(u); });
        }
    }

    @Test
    void usuarioInexistenteDa404() throws Exception {
        send(put("/api/users/999999/password"), admin, "{\"password\":\"Clave12345\"}").andExpect(status().isNotFound());
    }
}
