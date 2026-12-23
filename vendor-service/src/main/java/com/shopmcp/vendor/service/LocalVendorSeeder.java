package com.shopmcp.vendor.service;

import com.shopmcp.vendor.entity.PickupAddress;
import com.shopmcp.vendor.entity.StoreProfile;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.repository.VendorRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
@Profile(LocalVendorSeeder.LOCAL_PROFILE)
public class LocalVendorSeeder {

    public static final String LOCAL_PROFILE = "local";

    private static final Logger log = LoggerFactory.getLogger(LocalVendorSeeder.class);
    private static final String ADMIN_ID = "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d";
    private static final String ASHA_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String PRIYA_ID = "9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f";
    private static final String ROHAN_ID = "c4d5e6f7-a8b9-4c0d-9e1f-2a3b4c5d6e7f";
    private static final String ACME_ID = "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7";
    private static final String KAVERI_ID = "8d4c2b1a-9e7f-4a6b-b5c4-d3e2f1a0b9c8";
    private static final String MASALA_ID = "2a3b4c5d-6e7f-4801-9a2b-3c4d5e6f7a8b";
    private static final String MASALA_REJECTION = "GSTIN does not match the business name on the GST portal";

    private final VendorRepository vendorRepository;

    public LocalVendorSeeder(VendorRepository vendorRepository) {
        this.vendorRepository = vendorRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        Flux.fromIterable(seedVendors())
                .concatMap(this::insertIfMissing)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Local vendor seeding failed")
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                })
                .subscribe();
    }

    private Mono<Vendor> insertIfMissing(SeedVendor seed) {
        return vendorRepository.findById(seed.vendor().id())
                .switchIfEmpty(Mono.defer(() -> vendorRepository.insert(seed.vendor(), seed.history())
                        .doOnNext(vendor -> log.atInfo().setMessage("Seeded vendor")
                                .addKeyValue("vendorId", vendor.id())
                                .log())));
    }

    private static List<SeedVendor> seedVendors() {
        return List.of(acmeAudio(), kaveriHandlooms(), mumbaiMasala());
    }

    private static SeedVendor acmeAudio() {
        Instant applied = Instant.parse("2026-09-01T11:05:12Z");
        Instant approved = Instant.parse("2026-09-02T06:30:00Z");
        StoreProfile profile = new StoreProfile("Acme Audio", "acme-audio",
                "Earbuds, headphones and speakers from top Indian brands.", "sales@acmeaudio.in", "+919876543210",
                PickupAddress.inIndia("42, 2nd Cross, Koramangala 5th Block", "Near Forum Mall", "Bengaluru",
                        "Karnataka", "560095"));
        Vendor vendor = Vendor.newApplication(ACME_ID, ASHA_ID, profile, "29ABCDE1234F1Z5", applied)
                .approve(ADMIN_ID, approved);
        return new SeedVendor(vendor, List.of(
                new VendorStatusHistory("6b0e1c2d-3f4a-4b5c-8d6e-7f8091a2b3c4", ACME_ID, null, VendorStatus.PENDING,
                        null, ASHA_ID, applied),
                new VendorStatusHistory("7c1f2d3e-4a5b-4c6d-9e7f-8091a2b3c4d5", ACME_ID, VendorStatus.PENDING,
                        VendorStatus.APPROVED, null, ADMIN_ID, approved)));
    }

    private static SeedVendor kaveriHandlooms() {
        Instant applied = Instant.parse("2026-10-13T07:45:10.218Z");
        StoreProfile profile = new StoreProfile("Kaveri Handlooms", "kaveri-handlooms",
                "Handwoven Mysore silk sarees and cotton dhotis, direct from weavers.", "contact@kaverihandlooms.in",
                "+919845012345", PickupAddress.inIndia("No. 18, Silk Weavers Colony", "Ashokapuram", "Mysuru",
                        "Karnataka", "570008"));
        Vendor vendor = Vendor.newApplication(KAVERI_ID, PRIYA_ID, profile, "29AAKCK4521M1ZQ", applied);
        return new SeedVendor(vendor, List.of(
                new VendorStatusHistory("8d2a3e4f-5b6c-4d7e-af80-91a2b3c4d5e6", KAVERI_ID, null,
                        VendorStatus.PENDING, null, PRIYA_ID, applied)));
    }

    private static SeedVendor mumbaiMasala() {
        Instant applied = Instant.parse("2026-10-10T08:12:44Z");
        Instant rejected = Instant.parse("2026-10-11T04:40:03Z");
        StoreProfile profile = new StoreProfile("Mumbai Masala Co", "mumbai-masala-co",
                "Stone-ground garam masala, sambar powder and pickles.", "orders@mumbaimasala.co.in",
                "+919820098765", PickupAddress.inIndia("Unit 7, Shree Ganesh Industrial Estate", "Andheri East",
                        "Mumbai", "Maharashtra", "400093"));
        Vendor vendor = Vendor.newApplication(MASALA_ID, ROHAN_ID, profile, "27AAPFU0939F1ZV", applied)
                .reject(MASALA_REJECTION, rejected);
        return new SeedVendor(vendor, List.of(
                new VendorStatusHistory("9e3b4f5a-6c7d-4e8f-b091-a2b3c4d5e6f7", MASALA_ID, null,
                        VendorStatus.PENDING, null, ROHAN_ID, applied),
                new VendorStatusHistory("af4c5a6b-7d8e-4f90-81a2-b3c4d5e6f7a8", MASALA_ID, VendorStatus.PENDING,
                        VendorStatus.REJECTED, MASALA_REJECTION, ADMIN_ID, rejected)));
    }

    private record SeedVendor(Vendor vendor, List<VendorStatusHistory> history) {
    }
}
