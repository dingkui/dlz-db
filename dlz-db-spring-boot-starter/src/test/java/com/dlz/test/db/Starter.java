package com.dlz.test.db;

import com.dlz.test.config.DlzDbConfigs;
import com.dlz.test.config.OptionPluginConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication()
@Import({DlzDbConfigs.class,OptionPluginConfig.class})
public class Starter{
    public static void main(String[] args) {
        SpringApplication.run(Starter.class, args);
    }
}
