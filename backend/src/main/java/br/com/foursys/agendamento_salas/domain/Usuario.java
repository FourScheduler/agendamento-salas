package br.com.foursys.agendamento_salas.domain;

import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

@Builder
@Entity
@Table(name = "usuarios")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Usuario {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String email;
    private String nome;
    @JsonIgnore
    private String password;
    @Enumerated(EnumType.STRING)
    private PerfilUsuario perfilUsuario;
    @JsonIgnore
    @Column(name = "microsoft_tenant_id", length = 36)
    private String microsoftTenantId;
    @JsonIgnore
    @Column(name = "microsoft_object_id", length = 36)
    private String microsoftObjectId;
}
