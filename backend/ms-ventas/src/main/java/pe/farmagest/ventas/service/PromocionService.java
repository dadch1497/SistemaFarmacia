package pe.farmagest.ventas.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmagest.ventas.dto.CrearPromocionRequest;
import pe.farmagest.ventas.dto.PromocionDto;
import pe.farmagest.ventas.dto.ValidarCuponRequest;
import pe.farmagest.ventas.dto.ValidarCuponResponse;
import pe.farmagest.ventas.entity.Cupon;
import pe.farmagest.ventas.entity.Promocion;
import pe.farmagest.ventas.repository.CuponRepository;
import pe.farmagest.ventas.repository.PromocionRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class PromocionService {

    private final PromocionRepository promocionRepository;
    private final CuponRepository cuponRepository;

    public PromocionService(PromocionRepository promocionRepository, CuponRepository cuponRepository) {
        this.promocionRepository = promocionRepository;
        this.cuponRepository = cuponRepository;
    }

    public List<PromocionDto> listarTodasPromociones() {
        return promocionRepository.findAll().stream()
                .map(this::mapearADto)
                .collect(Collectors.toList());
    }

    @Transactional
    public PromocionDto crearPromocion(CrearPromocionRequest request) {
        String codigo = normalizarCodigoDescuento(request.getCodigoDescuento(), request.getNombre());
        if (promocionRepository.existsByCodigoDescuentoIgnoreCase(codigo)) {
            throw new IllegalArgumentException("Ya existe una promoción con el código de descuento '" + codigo + "'.");
        }

        Promocion p = new Promocion();
        p.setNombre(request.getNombre().trim());
        p.setCodigoDescuento(codigo);
        p.setTipoAlcance(request.getTipoAlcance());
        p.setTipoDescuento(request.getTipoDescuento());
        p.setValorDescuento(request.getValorDescuento());
        p.setCantidadCondicion(request.getCantidadCondicion());
        p.setCantidadPagada(request.getCantidadPagada());
        p.setFechaInicio(request.getFechaInicio());
        p.setFechaFin(request.getFechaFin());
        p.setAplicaPorVencimiento(request.getAplicaPorVencimiento() != null && request.getAplicaPorVencimiento());
        p.setActivo(true);

        Promocion guardada = promocionRepository.save(p);
        return mapearADto(guardada);
    }

    private String normalizarCodigoDescuento(String codigoRaw, String nombre) {
        if (codigoRaw != null && !codigoRaw.trim().isEmpty()) {
            return codigoRaw.trim().toUpperCase().replaceAll("[^A-Z0-9_-]", "");
        }
        String base = (nombre != null ? nombre : "PROMO")
                .toUpperCase()
                .replaceAll("[^A-Z0-9]", "");
        if (base.length() > 6) base = base.substring(0, 6);
        if (base.isEmpty()) base = "PROMO";
        String sufijo = String.valueOf(System.currentTimeMillis() % 10000);
        return base + sufijo;
    }

    @Transactional
    public void cambiarEstadoPromocion(Long id, boolean activo) {
        promocionRepository.findById(id).ifPresent(p -> {
            p.setActivo(activo);
            promocionRepository.save(p);
        });
    }

    public List<PromocionDto> listarPromocionesVigentes() {
        return promocionRepository.findPromocionesVigentes(LocalDate.now()).stream()
                .map(this::mapearADto)
                .collect(Collectors.toList());
    }

    public ValidarCuponResponse validarCupon(ValidarCuponRequest request) {
        String codigo = request.getCodigo().trim().toUpperCase();
        Optional<Cupon> opt = cuponRepository.findByCodigoAndActivoTrue(codigo);

        if (opt.isEmpty()) {
            Optional<Promocion> promoOpt = promocionRepository.findByCodigoDescuentoIgnoreCaseAndActivoTrue(codigo);
            if (promoOpt.isPresent()) {
                return validarPromocionComoCupon(promoOpt.get(), request.getMontoVenta());
            }
            return ValidarCuponResponse.invalido("El cupón o código '" + codigo + "' no existe o no está activo.");
        }

        Cupon cupon = opt.get();

        if (cupon.getFechaExpiracion().isBefore(LocalDate.now())) {
            return ValidarCuponResponse.invalido("El cupón '" + codigo + "' ha expirado el " + cupon.getFechaExpiracion() + ".");
        }

        if (cupon.getUsosActuales() >= cupon.getUsosPermitidos()) {
            return ValidarCuponResponse.invalido("El cupón '" + codigo + "' alcanzó el límite máximo de usos permitidos.");
        }

        BigDecimal montoVenta = request.getMontoVenta() != null ? request.getMontoVenta() : BigDecimal.ZERO;
        BigDecimal descuentoCalculado = BigDecimal.ZERO;

        if (cupon.getPorcentajeDescuento() != null && cupon.getPorcentajeDescuento().compareTo(BigDecimal.ZERO) > 0) {
            descuentoCalculado = montoVenta.multiply(cupon.getPorcentajeDescuento())
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        } else if (cupon.getMontoFijoDescuento() != null && cupon.getMontoFijoDescuento().compareTo(BigDecimal.ZERO) > 0) {
            descuentoCalculado = cupon.getMontoFijoDescuento().min(montoVenta);
        }

        BigDecimal nuevoTotal = montoVenta.subtract(descuentoCalculado).max(BigDecimal.ZERO);

        ValidarCuponResponse resp = new ValidarCuponResponse();
        resp.setValido(true);
        resp.setCuponId(cupon.getId());
        resp.setCodigo(cupon.getCodigo());
        resp.setPorcentajeDescuento(cupon.getPorcentajeDescuento());
        resp.setMontoDescuentoCalculado(descuentoCalculado);
        resp.setNuevoTotal(nuevoTotal);
        resp.setMensaje("Cupón aplicado con éxito: " + cupon.getPorcentajeDescuento() + "% de descuento (S/ " + descuentoCalculado + ").");
        return resp;
    }

    @Transactional
    public void registrarUsoCupon(Long cuponId) {
        if (cuponId == null) return;
        cuponRepository.findById(cuponId).ifPresent(c -> {
            c.setUsosActuales(c.getUsosActuales() + 1);
            cuponRepository.save(c);
        });
    }

    private ValidarCuponResponse validarPromocionComoCupon(Promocion promo, BigDecimal montoBase) {
        LocalDate hoy = LocalDate.now();
        if (hoy.isBefore(promo.getFechaInicio()) || hoy.isAfter(promo.getFechaFin())) {
            return ValidarCuponResponse.invalido("El código '" + promo.getCodigoDescuento() + "' no está vigente (" + promo.getFechaInicio() + " al " + promo.getFechaFin() + ").");
        }

        BigDecimal montoVenta = montoBase != null ? montoBase : BigDecimal.ZERO;
        BigDecimal descuentoCalculado = BigDecimal.ZERO;

        if (promo.getTipoDescuento() == pe.farmagest.ventas.entity.TipoDescuento.PORCENTAJE && promo.getValorDescuento() != null) {
            descuentoCalculado = montoVenta.multiply(promo.getValorDescuento())
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        } else if (promo.getTipoDescuento() == pe.farmagest.ventas.entity.TipoDescuento.MONTO_FIJO && promo.getValorDescuento() != null) {
            descuentoCalculado = promo.getValorDescuento().min(montoVenta);
        }

        BigDecimal nuevoTotal = montoVenta.subtract(descuentoCalculado).max(BigDecimal.ZERO);

        ValidarCuponResponse resp = new ValidarCuponResponse();
        resp.setValido(true);
        resp.setCuponId(null);
        resp.setCodigo(promo.getCodigoDescuento());
        resp.setPorcentajeDescuento(promo.getTipoDescuento() == pe.farmagest.ventas.entity.TipoDescuento.PORCENTAJE ? promo.getValorDescuento() : null);
        resp.setMontoDescuentoCalculado(descuentoCalculado);
        resp.setNuevoTotal(nuevoTotal);
        resp.setMensaje("Promoción '" + promo.getNombre() + "' aplicada con éxito (S/ " + descuentoCalculado + ").");
        return resp;
    }

    public PromocionDto mapearADto(Promocion p) {
        PromocionDto dto = new PromocionDto();
        dto.setId(p.getId());
        dto.setNombre(p.getNombre());
        dto.setCodigoDescuento(p.getCodigoDescuento());
        dto.setTipoAlcance(p.getTipoAlcance());
        dto.setTipoDescuento(p.getTipoDescuento());
        dto.setValorDescuento(p.getValorDescuento());
        dto.setCantidadCondicion(p.getCantidadCondicion());
        dto.setCantidadPagada(p.getCantidadPagada());
        dto.setFechaInicio(p.getFechaInicio());
        dto.setFechaFin(p.getFechaFin());
        dto.setAplicaPorVencimiento(p.getAplicaPorVencimiento());
        dto.setActivo(p.getActivo());
        return dto;
    }
}
