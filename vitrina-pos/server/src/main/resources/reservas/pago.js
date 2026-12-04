// Envía solo el formulario del pago al banco (la página no tiene scripts en línea).
(function () { var f = document.getElementById('pago'); if (f) setTimeout(function () { f.submit(); }, 400); })();
