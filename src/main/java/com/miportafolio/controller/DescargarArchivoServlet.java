package com.miportafolio.controller;

import com.miportafolio.dao.ArchivoDAO;
import com.miportafolio.model.Archivo;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * DescargarArchivoServlet — sirve archivos para DESCARGA exclusiva (Attachment).
 *
 * GET /archivos/descargar/{id}  o  /archivos/descargar?id={id}
 *
 * A diferencia del visor inline, este endpoint SIEMPRE fuerza la descarga
 * directa al equipo del usuario con Content-Disposition: attachment y
 * el nombre de archivo original limpio.
 */
@WebServlet(name = "DescargarArchivoServlet",
            urlPatterns = {"/archivos/descargar", "/archivos/descargar/*"})
public class DescargarArchivoServlet extends HttpServlet {

    private final ArchivoDAO archivoDAO = new ArchivoDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {

        int id = resolverIdDesdeUrl(req);
        if (id <= 0) {
            res.sendError(HttpServletResponse.SC_BAD_REQUEST, "ID inválido");
            return;
        }

        Archivo archivo = archivoDAO.buscarPorId(id);
        if (archivo == null) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND, "Archivo no encontrado");
            return;
        }

        String nombreArchivo = archivo.getNombreArchivo() != null ? archivo.getNombreArchivo() : "archivo_descarga";
        String contentType   = ArchivoVisualizarServlet.detectarMime(nombreArchivo.toLowerCase());
        String encodedName   = URLEncoder.encode(nombreArchivo, StandardCharsets.UTF_8).replace("+", "%20");

        // 1. Si el archivo está en Supabase Storage (URL pública), redirigir directamente al CDN de Supabase con descarga forzada
        if (archivo.getUrlArchivo() != null && archivo.getUrlArchivo().startsWith("http")) {
            String downloadUrl = archivo.getUrlArchivo();
            if (!downloadUrl.contains("?")) downloadUrl += "?download=" + encodedName;
            res.setHeader("Cache-Control", "public, max-age=86400");
            res.sendRedirect(downloadUrl);
            return;
        }

        // 2. Buscar fichero físico local (con respaldo en Supabase)
        File f = resolverFicheroLocal(archivo.getUrlArchivo());
        if (f == null || !f.exists() || !f.isFile()) {
            if (archivo.getUrlArchivo() != null && !archivo.getUrlArchivo().isBlank()
                    && com.miportafolio.config.SupabaseConfig.isConfigured()) {
                String supabaseUrl = com.miportafolio.config.SupabaseConfig.getUrl()
                        + "/storage/v1/object/public/"
                        + com.miportafolio.config.SupabaseConfig.getBucket()
                        + "/" + archivo.getUrlArchivo()
                        + "?download=" + encodedName;
                res.setHeader("Cache-Control", "public, max-age=86400");
                res.sendRedirect(supabaseUrl);
                return;
            }
            res.sendError(HttpServletResponse.SC_NOT_FOUND, "Fichero físico no existe");
            return;
        }

        res.setContentType(contentType);
        res.setContentLengthLong(f.length());
        res.setHeader("Content-Disposition",
                "attachment; filename=\"" + nombreArchivo + "\"; filename*=UTF-8''" + encodedName);
        res.setHeader("X-Content-Type-Options", "nosniff");

        // Streaming con búfer
        try (InputStream in  = new BufferedInputStream(new FileInputStream(f));
             OutputStream out = res.getOutputStream()) {
            byte[] buf = new byte[16384];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
        }
    }

    /* ── helpers ─────────────────────────────────────────── */

    private File resolverFicheroLocal(String urlArchivo) {
        if (urlArchivo == null || urlArchivo.isBlank()) return null;

        String uploadDir = getServletContext().getRealPath("/uploads");
        File[] candidatos = new File[] {
            new File(uploadDir, urlArchivo),
            new File("/usr/local/tomcat/uploads", urlArchivo),
            new File(System.getProperty("java.io.tmpdir"), urlArchivo),
            new File(getServletContext().getRealPath("/"), urlArchivo)
        };

        for (File c : candidatos) {
            if (c.exists() && c.isFile()) return c;
        }
        return null;
    }

    private int resolverIdDesdeUrl(HttpServletRequest req) {
        String idParam = req.getParameter("id");
        if (idParam != null && !idParam.isBlank()) {
            try { return Integer.parseInt(idParam.trim()); }
            catch (NumberFormatException ignored) {}
        }
        String pathInfo = req.getPathInfo();
        if (pathInfo != null && pathInfo.length() > 1) {
            try { return Integer.parseInt(pathInfo.substring(1)); }
            catch (NumberFormatException ignored) {}
        }
        return -1;
    }
}
