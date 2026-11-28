package in.truerenewables.pgcontrol.request;

import in.truerenewables.pgcontrol.common.PageResult;
import in.truerenewables.pgcontrol.messaging.Messages;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/requests")
@PreAuthorize("hasAnyRole('OWNER','MANAGER','CARETAKER')")
public class RequestController {
    private final RequestService service;
    private final PhotoStorage photos;

    public RequestController(RequestService service, PhotoStorage photos) {
        this.service = service;
        this.photos = photos;
    }

    @GetMapping
    public PageResult<RequestService.RequestView> list(@RequestParam(required = false) Long propertyId,
                                                       @RequestParam(required = false) RequestService.Status status,
                                                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.list(propertyId, status, page, size);
    }

    @GetMapping("/{id}")
    public RequestService.RequestView get(@PathVariable Long id) { return service.get(id); }

    @GetMapping("/{id}/history")
    public List<RequestService.Event> history(@PathVariable Long id) { return service.history(id); }

    @PostMapping("/{id}/start")
    public RequestService.RequestView start(@PathVariable Long id) { return service.move(id, RequestService.Status.IN_PROGRESS); }

    @PostMapping("/{id}/done")
    public RequestService.RequestView done(@PathVariable Long id) { return service.move(id, RequestService.Status.DONE); }

    @PostMapping("/{id}/reopen")
    public RequestService.RequestView reopen(@PathVariable Long id) { return service.move(id, RequestService.Status.OPEN); }

    @GetMapping("/{id}/reply")
    public Messages.WaMessage reply(@PathVariable Long id) { return service.reply(id); }

    @GetMapping("/{id}/photo")
    public ResponseEntity<Resource> photo(@PathVariable Long id) {
        String name = service.photoName(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(PhotoStorage.contentType(name)))
                .body(new FileSystemResource(photos.resolve(name)));
    }
}
