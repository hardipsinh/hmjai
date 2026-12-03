package com.hmjai.admin;

import com.hmjai.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ModelCatalogController {
    private final ModelCatalog catalog;
    public ModelCatalogController(ModelCatalog catalog) { this.catalog=catalog; }

    @GetMapping("/api/v1/admin/models/catalog")
    public ModelCatalog.Catalog list(@RequestParam(name="directory",required=false) String directory) {
        try { return catalog.list(directory); }
        catch(IllegalArgumentException invalid) { throw new ApiException("INVALID_MODEL_DIRECTORY",invalid.getMessage(),400); }
    }
}
