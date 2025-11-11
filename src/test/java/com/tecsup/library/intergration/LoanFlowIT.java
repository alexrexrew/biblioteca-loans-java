package com.tecsup.library.integration;
import com.tecsup.library.model.Book;
import com.tecsup.library.model.Loan;
import com.tecsup.library.model.Member;
import com.tecsup.library.repo.mem.InMemoryBookRepository;
import com.tecsup.library.repo.mem.InMemoryLoanRepository;
import com.tecsup.library.repo.mem.InMemoryMemberRepository;
import com.tecsup.library.service.DomainException;
import com.tecsup.library.service.LoanService;
import com.tecsup.library.util.ClockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;
class LoanFlowIT {
    private LoanService loanService;
    private InMemoryBookRepository bookRepo;
    private InMemoryMemberRepository memberRepo;
    @BeforeEach
    void setup() {
        // 1. Fijar el tiempo para tests deterministas
        Clock fixedClock = Clock.fixed(
                LocalDate.of(2025, 11, 1).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()
        );
        ClockProvider.setFixedClock(fixedClock);
        // 2. Instanciar repositorios y el servicio
        bookRepo = new InMemoryBookRepository();
        memberRepo = new InMemoryMemberRepository();
        InMemoryLoanRepository loanRepo = new InMemoryLoanRepository();
        loanService = new LoanService(bookRepo, memberRepo, loanRepo);
        // 3. Crear datos iniciales (Seed data)
        bookRepo.save(new Book("978-0321356680", "Effective Java"));
        bookRepo.save(new Book("978-1617290823", "Java Concurrency in Practice"));
        bookRepo.save(new Book("978-1934356061", "Clean Code"));
        memberRepo.save(new Member("M001", "Alice Smith"));
        memberRepo.save(new Member("M002", "Bob Johnson"));
    }
    @Test
    void flujoExitoso_prestarYDevolverSinMulta() {
        // Prestar libro
        Loan loan = loanService.loanBook("978-0321356680", "M001");
        // El libro debe estar marcado como no disponible (R6)
        assertFalse(bookRepo.findByIsbn("978-0321356680").get().isAvailable());
        // El socio debe tener 1 préstamo activo (R6)
        assertEquals(1, memberRepo.findById("M001").get().getActiveLoans());
        assertEquals(LocalDate.of(2025, 11, 1).plusDays(14), loan.getDueDate());
        // Avanzar el tiempo a una fecha antes del vencimiento (e.g., 2025-11-10)
        ClockProvider.setFixedClock(Clock.fixed(
                LocalDate.of(2025, 11, 10).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()
        ));
        // Devolver libro
        BigDecimal fee = loanService.returnBook(loan.getId());
        // R5: No debe haber multa
        assertEquals(BigDecimal.ZERO, fee);
        // El libro debe estar disponible de nuevo (R6)
        assertTrue(bookRepo.findByIsbn("978-0321356680").get().isAvailable());
        // El socio debe tener 0 préstamos activos (R6)
        assertEquals(0, memberRepo.findById("M001").get().getActiveLoans());
    }
    @Test
    void noPermitePrestarLibroYaPrestado_R1() {
        // 1. Prestar libro normalmente
        loanService.loanBook("978-0321356680", "M001");
        // 2. Intentar prestar el mismo libro a otro socio
        DomainException exception = assertThrows(DomainException.class, () -> {
            loanService.loanBook("978-0321356680", "M002");
        });
        // R1: Mensaje de error esperado
        assertTrue(exception.getMessage().contains("Libro no disponible"));
    }
    @Test
    void noPermiteMasDeTresPrestamosActivos_R2() {
        // 1. Prestar 3 libros (límite máximo)
        loanService.loanBook("978-0321356680", "M001");
        loanService.loanBook("978-1617290823", "M001");
        loanService.loanBook("978-1934356061", "M001");
        // Verificar que el socio tiene 3 préstamos
        assertEquals(3, memberRepo.findById("M001").get().getActiveLoans());
        // 2. Intentar prestar un cuarto libro
        DomainException exception = assertThrows(DomainException.class, () -> {
            // Se necesita un cuarto libro para la prueba, simular que existe uno
            bookRepo.save(new Book("978-0000000001", "Fourth Book"));
            loanService.loanBook("978-0000000001", "M001");
        });
        // R2: Mensaje de error esperado
        assertTrue(exception.getMessage().contains("Máximo de préstamos activos alcanzado"));
    }
    @Test
    void noPermitePrestarSiHayMora_R3() {
        // 1. Prestar un libro
        loanService.loanBook("978-0321356680", "M001"); // Due date: 2025-11-15
        // 2. Avanzar el tiempo a un día después del vencimiento (2025-11-16)
        ClockProvider.setFixedClock(Clock.fixed(
                LocalDate.of(2025, 11, 16).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()
        ));
        // 3. Intentar prestar un segundo libro
        DomainException exception = assertThrows(DomainException.class, () -> {
            loanService.loanBook("978-1617290823", "M001");
        });
        // R3: Mensaje de error esperado
        assertTrue(exception.getMessage().contains("Socio con préstamo vencido"));
    }
    @Test
    void calculaMultaEnDevolucionTardia_R5() {
        // 1. Prestar libro
        Loan loan = loanService.loanBook("978-0321356680", "M001"); // Due date: 2025-11-15
        // 2. Avanzar el tiempo a una fecha tardía (e.g., 5 días de retraso: 2025-11-20)
        ClockProvider.setFixedClock(Clock.fixed(
                LocalDate.of(2025, 11, 20).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()
        ));
        // 3. Devolver libro
        BigDecimal fee = loanService.returnBook(loan.getId());
        // R5: Multa esperada: 5 días * 1.50 = 7.50
        BigDecimal expectedFee = new BigDecimal("7.5");
        assertEquals(expectedFee, fee);
    }
}