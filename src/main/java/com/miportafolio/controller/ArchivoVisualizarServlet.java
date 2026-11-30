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
 * ArchivoVisualizarServlet — sirve archivos para visualización INLINE.
 *
 * GET /archivos/ver/{id} o /archivos/ver?id={id}
 *
 * Abre cualquier archivo (PDF, Word, Imágenes, Audio, Texto) directamente
 * dentro del navegador o en el visor integrado sin forzar la descarga.
 * Incluye cabeceras CORS y Content-Disposition inline para visualización óptima.
 */
@WebServlet(name = "ArchivoVisualizarServlet",
            urlPatterns = {"/archivos/ver", "/archivos/ver/*"})
public class ArchivoVisualizarServlet extends HttpServlet {

    private final ArchivoDAO archivoDAO = new ArchivoDAO();

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse res) {
        res.setHeader("Access-Control-Allow-Origin", "*");
        res.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "*");
        res.setStatus(HttpServletResponse.SC_OK);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {

        res.setHeader("Access-Control-Allow-Origin", "*");
        res.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "*");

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

        String nombreArchivo = archivo.getNombreArchivo() != null ? archivo.getNombreArchivo() : "documento";
        String contentType   = detectarMime(nombreArchivo.toLowerCase());
        String encoded       = URLEncoder.encode(nombreArchivo, StandardCharsets.UTF_8).replace("+", "%20");

        // 1. Si el archivo está en Supabase Storage (URL pública), REDIRIGIR INMEDIATAMENTE
        // Esto permite que el navegador descargue la imagen/documento a máxima velocidad
        // directamente desde el CDN de Supabase con caché HTTP/2 (en menos de 50ms)
        if (archivo.getUrlArchivo() != null && archivo.getUrlArchivo().startsWith("http")) {
            res.setHeader("Access-Control-Allow-Origin", "*");
            res.setHeader("Cache-Control", "public, max-age=86400");
            res.sendRedirect(archivo.getUrlArchivo());
            return;
        }

        // 2. Buscar fichero físico local en las rutas posibles (despliegue local y Render)
        File f = resolverFicheroLocal(archivo.getUrlArchivo());
        if (f == null || !f.exists()) {
            if (archivo.getUrlArchivo() != null && !archivo.getUrlArchivo().isBlank()
                    && com.miportafolio.config.SupabaseConfig.isConfigured()) {
                String supabaseUrl = com.miportafolio.config.SupabaseConfig.getUrl()
                        + "/storage/v1/object/public/"
                        + com.miportafolio.config.SupabaseConfig.getBucket()
                        + "/" + archivo.getUrlArchivo();
                res.setHeader("Access-Control-Allow-Origin", "*");
                res.setHeader("Cache-Control", "public, max-age=86400");
                res.sendRedirect(supabaseUrl);
                return;
            }
            res.sendError(HttpServletResponse.SC_NOT_FOUND, "Fichero físico no encontrado");
            return;
        }

        res.setContentType(contentType);
        res.setContentLengthLong(f.length());
        res.setHeader("Content-Disposition",
                "inline; filename=\"" + nombreArchivo + "\"; filename*=UTF-8''" + encoded);
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Cache-Control", "public, max-age=3600");

        // Streaming con búfer eficiente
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

        // Rutas candidatas
        String uploadDir = getServletContext().getRealPath("/uploads");
        File[] candidatos = new File[] {
            new File(uploadDir, urlArchivo),
            new File("/usr/local/tomcat/uploads", urlArchivo),
            new File(System.getProperty("java.io.tmpdir"), urlArchivo),
            new File(getServletContext().getRealPath("/"), urlArchivo)
        };

        for (File c : candidatos) {
            if (c.exists() && c.isFile()) {
                return c;
            }
        }
        return null;
    }

    public static String detectarMime(String nombre) {
        if (nombre == null) return "application/octet-stream";
        String n = nombre.toLowerCase();

        // Documentos
        if (n.endsWith(".pdf"))  return "application/pdf";
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".doc"))  return "application/msword";
        if (n.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (n.endsWith(".ppt"))  return "application/vnd.ms-powerpoint";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".xls"))  return "application/vnd.ms-excel";

        // Imágenes
        if (n.endsWith(".png"))  return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif"))  return "image/gif";
        if (n.endsWith(".svg"))  return "image/svg+xml";
        if (n.endsWith(".bmp"))  return "image/bmp";
        if (n.endsWith(".ico"))  return "image/x-icon";

        // Audio
        if (n.endsWith(".mp3"))  return "audio/mpeg";
        if (n.endsWith(".wav"))  return "audio/wav";
        if (n.endsWith(".ogg"))  return "audio/ogg";

        // Texto / Código
        if (n.endsWith(".txt"))  return "text/plain; charset=UTF-8";
        if (n.endsWith(".json")) return "application/json; charset=UTF-8";
        if (n.endsWith(".xml"))  return "application/xml; charset=UTF-8";
        if (n.endsWith(".sql"))  return "text/plain; charset=UTF-8";
        if (n.endsWith(".java")) return "text/plain; charset=UTF-8";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html; charset=UTF-8";
        if (n.endsWith(".css"))  return "text/css; charset=UTF-8";
        if (n.endsWith(".md"))   return "text/markdown; charset=UTF-8";

        // Comprimidos
        if (n.endsWith(".zip"))  return "application/zip";
        if (n.endsWith(".rar"))  return "application/x-rar-compressed";

        return "application/octet-stream";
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
