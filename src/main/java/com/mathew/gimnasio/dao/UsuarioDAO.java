/**
 * Autor: Mathew Lara
 * Fecha: 08/06/2026
 */
package com.mathew.gimnasio.dao;

import com.mathew.gimnasio.configuracion.ConexionDB;
import com.mathew.gimnasio.modelos.Usuario;
import com.mathew.gimnasio.util.SecurityUtil;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * DAO DE USUARIOS
 * Componente de acceso a datos principal para la gestión de cuentas e identidades.
 * Administra transacciones relacionales complejas, validación de factores de autenticación,
 * activación de perfiles y el control de sesiones seguras.
 */
public class UsuarioDAO {

    // ================================================================
    // 1. REGISTRO ATÓMICO (TRANSACCIÓN RELACIONAL COMPLETA)
    // ================================================================

    /**
     * REGISTRAR NUEVO USUARIO
     * Procesa la creación de una nueva identidad de usuario ejecutando una transacción atómica
     * que abarca el registro de credenciales, el perfil de cliente y la generación del token de verificación.
     * Parametro u: Objeto Usuario con la información base proporcionada.
     * Parametro codigoGenerado: Token de seguridad pre-calculado para validación.
     * Retorna: Verdadero si la transacción completa finaliza exitosamente; falso en caso de rollback.
     */
    public boolean registrarNuevoUsuario(Usuario u, String codigoGenerado) {
        Connection conn = null;
        PreparedStatement psUsuario = null;
        PreparedStatement psCliente = null;
        PreparedStatement psCodigo = null;
        ResultSet rs = null;

        try {
            conn = ConexionDB.getConnection();
            conn.setAutoCommit(false);

            String nombre = (u.getNombre() != null) ? u.getNombre().trim() : "N/A";
            String apellido = (u.getApellido() != null) ? u.getApellido().trim() : "N/A";
            String cedula = limpiarTexto(u.getCedula());
            String telefono = limpiarTexto(u.getTelefono());
            java.sql.Date fechaSql = parseFecha(u.getFechaNacimiento());

            // --- A. Inserción en usuarios (ahora con nombre, apellido, cedula, telefono y fecha) ---
            String sqlUsuario = "INSERT INTO usuarios (id_rol, usuario, contrasena, activo, nombre, apellido, cedula, telefono, fecha_nacimiento) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
            psUsuario = conn.prepareStatement(sqlUsuario, Statement.RETURN_GENERATED_KEYS);

            psUsuario.setInt(1, u.getIdRol());
            psUsuario.setString(2, u.getUsuario());
            psUsuario.setString(3, SecurityUtil.encriptar(u.getContrasena()));
            psUsuario.setBoolean(4, false);
            psUsuario.setString(5, nombre);
            psUsuario.setString(6, apellido);
            psUsuario.setString(7, cedula);
            psUsuario.setString(8, telefono);
            psUsuario.setDate(9, fechaSql);

            if (psUsuario.executeUpdate() == 0) throw new SQLException("Fallo al insertar usuario.");

            rs = psUsuario.getGeneratedKeys();
            int idGenerado = 0;
            if (rs.next()) {
                idGenerado = rs.getInt(1);
                u.setIdUsuario(idGenerado);
            }

            // --- B. Inserción de perfil de cliente ---
            String emailLimpio = (u.getEmail() != null) ? u.getEmail().trim().toLowerCase() : null;

            String sqlCliente = "INSERT INTO clientes (id_usuario, nombre, apellido, email, telefono, fecha_nacimiento) VALUES (?, ?, ?, ?, ?, ?)";
            psCliente = conn.prepareStatement(sqlCliente);
            psCliente.setInt(1, idGenerado);
            psCliente.setString(2, nombre);
            psCliente.setString(3, apellido);
            psCliente.setString(4, emailLimpio);
            psCliente.setString(5, telefono);
            psCliente.setDate(6, fechaSql);
            psCliente.executeUpdate();

            // --- C. Inserción de token de verificación ---
            String sqlCodigo = "INSERT INTO codigos_verificacion (id_usuario, codigo, fecha_expiracion) VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '15 minutes')";
            psCodigo = conn.prepareStatement(sqlCodigo);
            psCodigo.setInt(1, idGenerado);
            psCodigo.setString(2, codigoGenerado);
            psCodigo.executeUpdate();

            conn.commit();
            return true;

        } catch (SQLException e) {
            e.printStackTrace();
            try { if (conn != null) conn.rollback(); } catch (SQLException ex) {}
            return false;
        } finally {
            try { if (rs != null) rs.close(); } catch (Exception e) {}
            try { if (psUsuario != null) psUsuario.close(); } catch (Exception e) {}
            try { if (psCliente != null) psCliente.close(); } catch (Exception e) {}
            try { if (psCodigo != null) psCodigo.close(); } catch (Exception e) {}
            try { if (conn != null) conn.close(); } catch (Exception e) {}
        }
    }

    // ==========================================
    // 2. VALIDAR CÓDIGO POR EMAIL
    // ==========================================

    /**
     * VALIDAR TOKEN POR CORREO
     * Verifica la validez y vigencia del token de seguridad asociado a un correo electrónico
     * específico para completar el proceso de activación de la cuenta.
     * Parametro email: Dirección de correo electrónico del usuario.
     * Parametro codigoIngresado: Token de seguridad proveído por el usuario.
     * Retorna: Verdadero si la validación es correcta y la cuenta se activa.
     */
    public boolean validarCodigoPorEmail(String email, String codigoIngresado) {
        Connection conn = null;
        PreparedStatement ps = null;
        ResultSet rs = null;

        try {
            conn = ConexionDB.getConnection();
            String emailLimpio = email.trim().toLowerCase();

            String sqlBuscarId = "SELECT id_usuario FROM clientes WHERE LOWER(email) = ? UNION SELECT id_usuario FROM entrenadores WHERE LOWER(email) = ?";
            ps = conn.prepareStatement(sqlBuscarId);
            ps.setString(1, emailLimpio);
            ps.setString(2, emailLimpio);
            rs = ps.executeQuery();

            int idEncontrado = -1;
            if (rs.next()) idEncontrado = rs.getInt("id_usuario");
            rs.close(); ps.close();

            if (idEncontrado == -1) return false;

            String sqlValidar = "SELECT id_codigo, codigo FROM codigos_verificacion WHERE id_usuario = ? AND codigo = ? AND usado = FALSE";
            ps = conn.prepareStatement(sqlValidar);
            ps.setInt(1, idEncontrado);
            ps.setString(2, codigoIngresado.trim());
            rs = ps.executeQuery();

            if (rs.next()) {
                int idCodigo = rs.getInt("id_codigo");
                ps.close();
                ps = conn.prepareStatement("UPDATE codigos_verificacion SET usado = TRUE WHERE id_codigo = ?");
                ps.setInt(1, idCodigo);
                ps.executeUpdate();

                activarUsuario(idEncontrado);
                return true;
            }

        } catch (Exception e) { e.printStackTrace(); }
        finally { try { if(conn!=null) conn.close(); } catch(Exception e){} }
        return false;
    }

    // ==========================================
    // 3. ACTIVAR USUARIO
    // ==========================================

    /**
     * ACTIVAR CUENTA DE USUARIO
     * Actualiza el estado lógico de la cuenta a activo tras superar un proceso de validación.
     * Parametro idUsuario: Identificador de la cuenta.
     * Retorna: Verdadero si la actualización en base de datos es exitosa.
     */
    public boolean activarUsuario(int idUsuario) {
        String sql = "UPDATE usuarios SET activo = TRUE WHERE id_usuario = ?";
        try (Connection conn = ConexionDB.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idUsuario);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) { return false; }
    }

    // ==========================================
    // 4. LOGIN
    // ==========================================

    /**
     * AUTENTICAR USUARIO (LOGIN)
     * Procesa las credenciales de ingreso evaluando el identificador (usuario o email) y
     * validando criptográficamente la contraseña almacenada. Determina el perfil y sucursal correspondientes.
     * Parametro userOrEmail: Cadena con el nombre de usuario o correo.
     * Parametro pass: Contraseña ingresada en texto plano.
     * Retorna: Objeto Usuario poblado con la sesión autorizada, o nulo si las credenciales son inválidas.
     */
    public Usuario login(String userOrEmail, String pass) {
        String sql = "SELECT u.*, c.email as email_cliente, e.email as email_entrenador " +
                "FROM usuarios u " +
                "LEFT JOIN clientes c ON u.id_usuario = c.id_usuario " +
                "LEFT JOIN entrenadores e ON u.id_usuario = e.id_usuario " +
                "WHERE LOWER(u.usuario) = LOWER(?) OR LOWER(c.email) = LOWER(?) OR LOWER(e.email) = LOWER(?)";

        Usuario u = null;
        try (Connection conn = ConexionDB.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            String term = userOrEmail.trim();
            ps.setString(1, term);
            ps.setString(2, term);
            ps.setString(3, term);

            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                if (SecurityUtil.verificar(pass, rs.getString("contrasena"))) {
                    u = new Usuario();
                    u.setIdUsuario(rs.getInt("id_usuario"));
                    u.setIdRol(rs.getInt("id_rol"));
                    u.setUsuario(rs.getString("usuario"));
                    u.setActivo(rs.getBoolean("activo"));

                    // Aislamiento de acceso por sucursal (Multi-Tenant)
                    u.setIdEmpresa(rs.getInt("id_empresa"));

                    String email = rs.getString("email_cliente");
                    if (email == null) email = rs.getString("email_entrenador");
                    u.setEmail(email);

                    u.setContrasena(null);
                }
            }
        } catch (Exception e) { e.printStackTrace(); }
        return u;
    }

    // ==========================================
    // MÉTODO ESTADÍSTICO (DASHBOARD ADMIN)
    // ==========================================

    /**
     * OBTENER MÉTRICAS BÁSICAS DEL ADMINISTRADOR
     * Consolida los volúmenes de clientes, entrenadores e ingresos generados
     * aislando la información por empresa.
     * Parametro idEmpresa: Identificador de la sucursal.
     * Retorna: JSON estructurado con las métricas requeridas.
     */
    public String getAdminStatsJSON(int idEmpresa) {
        int totalClientes = 0;
        int totalEntrenadores = 0;
        double ingresos = 0.0;

        try (Connection conn = ConexionDB.getConnection()) {
            PreparedStatement ps1 = conn.prepareStatement("SELECT COUNT(*) FROM clientes WHERE id_empresa = ?");
            ps1.setInt(1, idEmpresa);
            ResultSet rs1 = ps1.executeQuery();
            if(rs1.next()) totalClientes = rs1.getInt(1);

            PreparedStatement ps2 = conn.prepareStatement("SELECT COUNT(*) FROM entrenadores WHERE id_empresa = ?");
            ps2.setInt(1, idEmpresa);
            ResultSet rs2 = ps2.executeQuery();
            if(rs2.next()) totalEntrenadores = rs2.getInt(1);

            PreparedStatement ps3 = conn.prepareStatement("SELECT COALESCE(SUM(monto_pagado), 0) FROM pagos WHERE id_empresa = ?");
            ps3.setInt(1, idEmpresa);
            ResultSet rs3 = ps3.executeQuery();
            if(rs3.next()) ingresos = rs3.getDouble(1);

        } catch(Exception e) {
            e.printStackTrace();
        }

        return "{\"totalClientes\": " + totalClientes + ", \"totalEntrenadores\": " + totalEntrenadores + ", \"ingresos\": " + ingresos + "}";
    }

    // ==========================================
    // GESTIÓN DE USUARIOS (PANEL ADMIN)
    // ==========================================

    /**
     * OBTENER USUARIOS PARA ADMINISTRACIÓN
     * Recupera el catálogo completo de cuentas activas e inactivas pertenecientes
     * a una empresa en particular, unificando perfiles técnicos y de clientes.
     * Parametro idEmpresa: Identificador de la sucursal a consultar.
     * Retorna: JSON Array serializado con los datos de las cuentas.
     */
    public String obtenerUsuariosParaAdminJSON(int idEmpresa) {
        StringBuilder json = new StringBuilder("[");

        String sql = "SELECT u.id_usuario, u.usuario, u.nombre, u.apellido, u.activo, r.nombre_rol, " +
                "u.cedula, COALESCE(u.telefono, c.telefono) AS telefono, " +
                "COALESCE(u.fecha_nacimiento, c.fecha_nacimiento) AS fecha_nacimiento, " +
                "COALESCE(c.email, e.email) AS email " +
                "FROM usuarios u " +
                "INNER JOIN roles r ON u.id_rol = r.id_rol " +
                "LEFT JOIN clientes c ON u.id_usuario = c.id_usuario " +
                "LEFT JOIN entrenadores e ON u.id_usuario = e.id_usuario " +
                "WHERE u.id_empresa = ? " +
                "ORDER BY u.id_rol ASC, u.id_usuario DESC";

        try (Connection conn = ConexionDB.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setInt(1, idEmpresa);

            try (ResultSet rs = ps.executeQuery()) {
                boolean first = true;
                while (rs.next()) {
                    if (!first) json.append(",");
                    Date fn = rs.getDate("fecha_nacimiento");
                    json.append("{")
                            .append("\"id\":").append(rs.getInt("id_usuario")).append(",")
                            .append("\"usuario\":\"").append(rs.getString("usuario")).append("\",")
                            .append("\"nombre\":\"").append(rs.getString("nombre") != null ? rs.getString("nombre") : "").append("\",")
                            .append("\"apellido\":\"").append(rs.getString("apellido") != null ? rs.getString("apellido") : "").append("\",")
                            .append("\"rol\":\"").append(rs.getString("nombre_rol")).append("\",")
                            .append("\"activo\":").append(rs.getBoolean("activo")).append(",")
                            .append("\"email\":\"").append(rs.getString("email") != null ? rs.getString("email") : "").append("\",")
                            .append("\"telefono\":\"").append(rs.getString("telefono") != null ? rs.getString("telefono") : "").append("\",")
                            .append("\"cedula\":\"").append(rs.getString("cedula") != null ? rs.getString("cedula") : "").append("\",")
                            .append("\"fechaNacimiento\":\"").append(fn != null ? fn.toString() : "").append("\"")
                            .append("}");
                    first = false;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        json.append("]");
        return json.toString();
    }

    /**
     * CAMBIAR ESTADO LOGICO DE USUARIO
     * Modifica los permisos de acceso al sistema bloqueando o habilitando perfiles de usuario.
     * Parametro idUsuario: Identificador de la cuenta.
     * Parametro nuevoEstado: Valor booleano del estado deseado.
     * Retorna: Estado de la actualización en el registro.
     */
    public boolean cambiarEstadoUsuario(int idUsuario, boolean nuevoEstado) {
        String sql = "UPDATE usuarios SET activo = ? WHERE id_usuario = ?";
        try (Connection conn = ConexionDB.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, nuevoEstado);
            ps.setInt(2, idUsuario);
            return ps.executeUpdate() > 0;
        } catch (Exception e) { return false; }
    }

    /**
     * AGREGAR PERSONAL ADMINISTRATIVO (CREACIÓN MANUAL)
     * Ejecuta una transacción orientada a crear cuentas corporativas de forma directa,
     * validando el rol de destino y generando el perfil asociado (entrenador o cliente).
     * Parametro u: Estructura del nuevo perfil corporativo.
     * Retorna: Confirmación del bloque transaccional.
     */
    public boolean agregarPersonalAdmin(Usuario u) {
        Connection conn = null;
        try {
            conn = ConexionDB.getConnection();
            conn.setAutoCommit(false);

            String cedula = limpiarTexto(u.getCedula());
            String telefono = limpiarTexto(u.getTelefono());
            java.sql.Date fechaSql = parseFecha(u.getFechaNacimiento());

            String sqlUser = "INSERT INTO usuarios (id_rol, usuario, contrasena, activo, nombre, apellido, cedula, telefono, fecha_nacimiento, id_empresa) VALUES (?, ?, ?, true, ?, ?, ?, ?, ?, ?)";
            int nuevoIdUsuario = -1;

            try (PreparedStatement ps = conn.prepareStatement(sqlUser, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, u.getIdRol());
                ps.setString(2, u.getUsuario());
                ps.setString(3, SecurityUtil.encriptar(u.getContrasena()));
                ps.setString(4, u.getNombre());
                ps.setString(5, u.getApellido());
                ps.setString(6, cedula);
                ps.setString(7, telefono);
                ps.setDate(8, fechaSql);
                ps.setInt(9, u.getIdEmpresa());
                ps.executeUpdate();

                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) {
                    nuevoIdUsuario = rs.getInt(1);
                }
            }

            if (nuevoIdUsuario == -1) {
                conn.rollback();
                return false;
            }

            if (u.getIdRol() == 4) { // Entidad Cliente
                String sqlCli = "INSERT INTO clientes (id_usuario, nombre, apellido, email, telefono, fecha_nacimiento, id_empresa) VALUES (?, ?, ?, ?, ?, ?, ?)";
                try (PreparedStatement psCli = conn.prepareStatement(sqlCli)) {
                    psCli.setInt(1, nuevoIdUsuario);
                    psCli.setString(2, u.getNombre());
                    psCli.setString(3, u.getApellido());
                    psCli.setString(4, u.getEmail());
                    psCli.setString(5, telefono);
                    psCli.setDate(6, fechaSql);
                    psCli.setInt(7, u.getIdEmpresa());
                    psCli.executeUpdate();
                }
            } else if (u.getIdRol() == 3) { // Entidad Entrenador
                String sqlEnt = "INSERT INTO entrenadores (id_usuario, nombre, apellido, email, id_empresa) VALUES (?, ?, ?, ?, ?)";
                try (PreparedStatement psEnt = conn.prepareStatement(sqlEnt)) {
                    psEnt.setInt(1, nuevoIdUsuario);
                    psEnt.setString(2, u.getNombre());
                    psEnt.setString(3, u.getApellido());
                    psEnt.setString(4, u.getEmail());
                    psEnt.setInt(5, u.getIdEmpresa());
                    psEnt.executeUpdate();
                }
            }

            conn.commit();
            return true;

        } catch (Exception e) {
            e.printStackTrace();
            try { if (conn != null) conn.rollback(); } catch (Exception ex) {}
            return false;
        } finally {
            try { if (conn != null) { conn.setAutoCommit(true); conn.close(); } } catch (Exception e) {}
        }
    }

    /**
     * EDITAR PERSONAL ADMINISTRATIVO
     * Procesa la modificación de datos y credenciales asociadas a un perfil corporativo
     * ya existente en el sistema, asegurando la consistencia cruzada en las entidades.
     * Parametro u: Estructura del perfil con los datos a persistir.
     * Retorna: Estado de la actualización en base de datos.
     */
    public boolean editarPersonalAdmin(Usuario u) {
        Connection conn = null;
        try {
            conn = ConexionDB.getConnection();
            conn.setAutoCommit(false);

            String cedula = limpiarTexto(u.getCedula());
            String telefono = limpiarTexto(u.getTelefono());
            java.sql.Date fechaSql = parseFecha(u.getFechaNacimiento());

            boolean cambiaPass = (u.getContrasena() != null && !u.getContrasena().trim().isEmpty());
            String sqlUser = cambiaPass
                    ? "UPDATE usuarios SET id_rol=?, usuario=?, contrasena=?, nombre=?, apellido=?, cedula=?, telefono=?, fecha_nacimiento=? WHERE id_usuario=?"
                    : "UPDATE usuarios SET id_rol=?, usuario=?, nombre=?, apellido=?, cedula=?, telefono=?, fecha_nacimiento=? WHERE id_usuario=?";

            try (PreparedStatement ps = conn.prepareStatement(sqlUser)) {
                ps.setInt(1, u.getIdRol());
                ps.setString(2, u.getUsuario());
                if (cambiaPass) {
                    ps.setString(3, SecurityUtil.encriptar(u.getContrasena()));
                    ps.setString(4, u.getNombre());
                    ps.setString(5, u.getApellido());
                    ps.setString(6, cedula);
                    ps.setString(7, telefono);
                    ps.setDate(8, fechaSql);
                    ps.setInt(9, u.getIdUsuario());
                } else {
                    ps.setString(3, u.getNombre());
                    ps.setString(4, u.getApellido());
                    ps.setString(5, cedula);
                    ps.setString(6, telefono);
                    ps.setDate(7, fechaSql);
                    ps.setInt(8, u.getIdUsuario());
                }
                ps.executeUpdate();
            }

            if (u.getIdRol() == 4) {
                String sqlCli = "UPDATE clientes SET nombre=?, apellido=?, email=?, telefono=?, fecha_nacimiento=? WHERE id_usuario=?";
                try (PreparedStatement psCli = conn.prepareStatement(sqlCli)) {
                    psCli.setString(1, u.getNombre());
                    psCli.setString(2, u.getApellido());
                    psCli.setString(3, u.getEmail());
                    psCli.setString(4, telefono);
                    psCli.setDate(5, fechaSql);
                    psCli.setInt(6, u.getIdUsuario());
                    psCli.executeUpdate();
                }
            } else if (u.getIdRol() == 3) {
                String sqlEnt = "UPDATE entrenadores SET nombre=?, apellido=?, email=? WHERE id_usuario=?";
                try (PreparedStatement psEnt = conn.prepareStatement(sqlEnt)) {
                    psEnt.setString(1, u.getNombre());
                    psEnt.setString(2, u.getApellido());
                    psEnt.setString(3, u.getEmail());
                    psEnt.setInt(4, u.getIdUsuario());
                    psEnt.executeUpdate();
                }
            }

            conn.commit();
            return true;

        } catch (Exception e) {
            e.printStackTrace();
            try { if (conn != null) conn.rollback(); } catch (Exception ex) {}
            return false;
        } finally {
            try { if (conn != null) { conn.setAutoCommit(true); conn.close(); } } catch (Exception e) {}
        }
    }

    /**
     * REGISTRAR TRAZA DE AUDITORÍA (ACCESO)
     * Inserta un evento de telemetría de seguridad documentando un intento de acceso a la plataforma.
     * Parametro idUsuario: Identificador de la cuenta operada.
     * Parametro ip: Dirección IPv4 / IPv6 de procedencia.
     * Parametro estado: Diagnóstico del intento de inicio de sesión ("Exitoso" o "Fallido").
     */
    public void registrarLogAcceso(int idUsuario, String ip, String estado) {
        if (ip != null && ip.length() > 45) {
            ip = ip.substring(0, 45);
        }

        boolean esExitoso = (estado != null && estado.equalsIgnoreCase("Exitoso"));

        String sql = "INSERT INTO logs_acceso (id_usuario, fecha_hora_log, direccion_ip, tipo_dispositivo, exitoso) VALUES (?, CURRENT_TIMESTAMP, ?, 'Navegador Web', ?)";

        try (Connection conn = ConexionDB.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            conn.setAutoCommit(true);

            ps.setInt(1, idUsuario);
            ps.setString(2, ip);
            ps.setBoolean(3, esExitoso);

            ps.executeUpdate();

        } catch (Exception e) {
            System.out.println("Error al guardar el log: " + e.getMessage());
        }
    }

    // ==========================================
    // MÓDULO: REPORTES GERENCIALES
    // ==========================================

    /**
     * GENERAR REPORTES ESTADÍSTICOS
     * Consolida diversas extracciones de la base de datos (rendimiento financiero mensual,
     * distribución de pagos y popularidad de membresías) en un objeto JSON unificado
     * para la capa de visualización.
     * Parametro idEmpresa: Identificador de la sucursal de origen.
     * Retorna: JSON estructurado con arreglos y métricas de analítica de datos.
     */
    public String getReportesJSON(int idEmpresa) {
        StringBuilder json = new StringBuilder("{");

        try (Connection conn = ConexionDB.getConnection()) {

            int totalClientes = 0;
            int clientesActivos = 0;

            PreparedStatement ps1 = conn.prepareStatement("SELECT COUNT(*) FROM usuarios WHERE id_rol = 4 AND id_empresa = ?");
            ps1.setInt(1, idEmpresa);
            ResultSet rs1 = ps1.executeQuery();
            if(rs1.next()) totalClientes = rs1.getInt(1);

            PreparedStatement ps2 = conn.prepareStatement("SELECT COUNT(*) FROM usuarios WHERE id_rol = 4 AND activo = TRUE AND id_empresa = ?");
            ps2.setInt(1, idEmpresa);
            ResultSet rs2 = ps2.executeQuery();
            if(rs2.next()) clientesActivos = rs2.getInt(1);

            double ingresosTotales = 0.0;
            double ingresosMes = 0.0;

            PreparedStatement ps3 = conn.prepareStatement("SELECT COALESCE(SUM(monto_pagado), 0) FROM pagos WHERE id_empresa = ?");
            ps3.setInt(1, idEmpresa);
            ResultSet rs3 = ps3.executeQuery();
            if(rs3.next()) ingresosTotales = rs3.getDouble(1);

            PreparedStatement ps4 = conn.prepareStatement("SELECT COALESCE(SUM(monto_pagado), 0) FROM pagos WHERE EXTRACT(MONTH FROM fecha_pago) = EXTRACT(MONTH FROM CURRENT_DATE) AND EXTRACT(YEAR FROM fecha_pago) = EXTRACT(YEAR FROM CURRENT_DATE) AND id_empresa = ?");
            ps4.setInt(1, idEmpresa);
            ResultSet rs4 = ps4.executeQuery();
            if(rs4.next()) ingresosMes = rs4.getDouble(1);

            json.append("\"ingresosPorMetodo\": [");
            String sqlMetodos = "SELECT metodo_pago, COALESCE(SUM(monto_pagado), 0) as total FROM pagos WHERE id_empresa = ? GROUP BY metodo_pago";
            PreparedStatement ps5 = conn.prepareStatement(sqlMetodos);
            ps5.setInt(1, idEmpresa);
            ResultSet rs5 = ps5.executeQuery();
            boolean first = true;
            while(rs5.next()) {
                if(!first) json.append(",");
                String metodo = rs5.getString("metodo_pago");
                if (metodo == null) metodo = "Otro";
                json.append("{\"metodo\": \"").append(metodo).append("\", \"total\": ").append(rs5.getDouble("total")).append("}");
                first = false;
            }
            json.append("],");

            json.append("\"membresiasPopulares\": [");
            String sqlMembresias = "SELECT m.nombre, COUNT(p.id_pago) as cantidad FROM pagos p JOIN membresias m ON p.id_membresia = m.id_membresia WHERE p.id_empresa = ? GROUP BY m.nombre";
            PreparedStatement ps6 = conn.prepareStatement(sqlMembresias);
            ps6.setInt(1, idEmpresa);
            ResultSet rs6 = ps6.executeQuery();
            first = true;
            while(rs6.next()) {
                if(!first) json.append(",");
                json.append("{\"nombre\": \"").append(rs6.getString("nombre")).append("\", \"cantidad\": ").append(rs6.getInt("cantidad")).append("}");
                first = false;
            }
            json.append("],");

            json.append("\"kpis\": {")
                    .append("\"totalClientes\": ").append(totalClientes).append(",")
                    .append("\"clientesActivos\": ").append(clientesActivos).append(",")
                    .append("\"ingresosTotales\": ").append(ingresosTotales).append(",")
                    .append("\"ingresosMes\": ").append(ingresosMes)
                    .append("}");

        } catch (Exception e) {
            System.out.println("Error en reportes: " + e.getMessage());
            return "{\"ingresosPorMetodo\": [], \"membresiasPopulares\": [], \"kpis\": {}}";
        }
        json.append("}");
        return json.toString();
    }

    // ==========================================
    // EXPORTACIÓN DE DATOS (CSV)
    // ==========================================

    /**
     * GENERAR REPORTE DE ACCESOS EN CSV
     * Construye un archivo de texto plano delimitado por comas con la bitácora
     * completa de auditoría de sesiones para cumplimiento de normativas de seguridad.
     * Parametro idEmpresa: Identificador de la sucursal de origen.
     * Retorna: Cadena String formateada según los estándares CSV.
     */
    public String getLogsAccesoCSV(int idEmpresa) {
        StringBuilder csv = new StringBuilder();
        csv.append("ID Registro,Usuario,Rol,Fecha y Hora,Direccion IP,Dispositivo,Estado de Ingreso\n");
        String sql = "SELECT l.id_log, u.usuario, r.nombre_rol, l.fecha_hora_log, l.direccion_ip, l.tipo_dispositivo, l.exitoso " +
                "FROM logs_acceso l INNER JOIN usuarios u ON l.id_usuario = u.id_usuario INNER JOIN roles r ON u.id_rol = r.id_rol " +
                "WHERE u.id_empresa = ? ORDER BY l.fecha_hora_log DESC";
        try (Connection conn = ConexionDB.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idEmpresa);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                csv.append(rs.getInt("id_log")).append(",")
                        .append(rs.getString("usuario")).append(",")
                        .append(rs.getString("nombre_rol")).append(",")
                        .append(rs.getString("fecha_hora_log")).append(",")
                        .append(rs.getString("direccion_ip")).append(",")
                        .append(rs.getString("tipo_dispositivo")).append(",")
                        .append(rs.getBoolean("exitoso") ? "Exitoso" : "Fallido").append("\n");
            }
        } catch (Exception e) { csv.append("Error al generar el reporte de auditoria.\n"); }
        return csv.toString();
    }

    /**
     * GENERAR REPORTE FINANCIERO EN CSV
     * Agrupa y totaliza los ingresos económicos procesados por la sucursal segmentados por
     * el método de recaudación, devolviendo la matriz de datos lista para exportación.
     * Parametro idEmpresa: Identificador de la sucursal de origen.
     * Retorna: Cadena String representativa de un archivo CSV.
     */
    public String getReporteIngresosCSV(int idEmpresa) {
        StringBuilder csv = new StringBuilder();
        csv.append("Metodo de Pago,Total Recaudado (USD)\n");
        String sql = "SELECT metodo_pago, COALESCE(SUM(monto_pagado), 0) as total FROM pagos WHERE id_empresa = ? GROUP BY metodo_pago";
        try (Connection conn = ConexionDB.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idEmpresa);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String metodo = rs.getString("metodo_pago");
                csv.append(metodo != null ? metodo : "Otro").append(",").append(rs.getDouble("total")).append("\n");
            }
        } catch (Exception e) { csv.append("Error al generar reporte de ingresos.\n"); }
        return csv.toString();
    }

    // -------------------------------------------------------------------------
    // STUBS COMPLEMENTARIOS
    // -------------------------------------------------------------------------
    public boolean validarCodigo2FA(int id, String c) { return false; }
    public List<Usuario> listar() { return new ArrayList<>(); }
    public Usuario obtenerPorId(int id) { return null; }
    public boolean actualizar(Usuario u) { return false; }
    public boolean eliminar(int id) { return false; }
    private java.sql.Date parseFecha(String fechaStr) {
        if (fechaStr == null || fechaStr.trim().isEmpty()) return null;
        try {
            return java.sql.Date.valueOf(fechaStr.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String limpiarTexto(String texto) {
        return (texto != null && !texto.trim().isEmpty()) ? texto.trim() : null;
    }
}