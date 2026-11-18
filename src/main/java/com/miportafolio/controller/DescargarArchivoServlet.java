package com.miportafolio.controller;

import com.miportafolio.dao.ArchivoDAO;
import com.miportafolio.model.Archivo;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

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

        // 1. Si el archivo está en Supabase Storage (URL pública), hacer streaming como attachment
        if (archivo.getUrlArchivo() != null && archivo.getUrlArchivo().startsWith("http")) {
            boolean streamed = streamDescargaRemota(archivo.getUrlArchivo(), contentType, nombreArchivo, encodedName, res);
            if (streamed) return;
            // Fallback con parámetro de descarga de Supabase
            String fallbackUrl = archivo.getUrlArchivo();
            if (!fallbackUrl.contains("?")) fallbackUrl += "?download=" + encodedName;
            res.sendRedirect(fallbackUrl);
            return;
        }

        // 2. Buscar fichero físico local
        File f = resolverFicheroLocal(archivo.getUrlArchivo());
        if (f == null || !f.exists() || !f.isFile()) {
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

    private boolean streamDescargaRemota(String remoteUrl, String contentType, String nombreArchivo, String encoded, HttpServletResponse res) {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.ALWAYS)
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest request = HttpRequest.newBuilder(URI.create(remoteUrl))
                    .timeout(Duration.ofSeconds(30))
                    .GET()
                    .build();

            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                res.setContentType(contentType);
                res.setHeader("Content-Disposition",
                        "attachment; filename=\"" + nombreArchivo + "\"; filename*=UTF-8''" + encoded);
                res.setHeader("X-Content-Type-Options", "nosniff");

                try (InputStream in = response.body(); OutputStream out = res.getOutputStream()) {
                    in.transferTo(out);
                    out.flush();
                }
                return true;
            }
        } catch (Exception e) {
            System.err.println("[Descargar] Aviso en streaming remoto (" + remoteUrl + "): " + e.getMessage());
        }
        return false;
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
