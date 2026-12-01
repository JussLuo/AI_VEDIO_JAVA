package com.ai168.vedio;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.mybatis.spring.annotation.MapperScan;

@SpringBootApplication
@EnableScheduling
@MapperScan("com.ai168.vedio.mapper")
public class VedioApplication {
    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(VedioApplication.class);
        ApplicationHome home = new ApplicationHome(VedioApplication.class);
        StandardEnvironment explicitConfiguration = new StandardEnvironment();
        explicitConfiguration.getPropertySources().addFirst(new SimpleCommandLinePropertySource(args));
        application.setDefaultProperties(LocalApplicationConfiguration.defaults(
                home.getDir().toPath(), explicitConfiguration));
        application.run(args);
    }
}
