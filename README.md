# Dialink Backend 💻

## Project Overview

Welcome to the backend repository for Dialink. This application provides the APIs and business logic that power the Dialink mobile healthcare booking experience. It is built with Spring Boot to provide a secure, scalable, and production-ready backend for user authentication, appointment management, and healthcare booking workflows.

### Key Features

- RESTful API for user registration and account management
- Secure authentication and authorization using JWT
- Appointment booking and lifecycle management for patients and healthcare providers
- Database persistence for user and appointment records
- Validation and business logic for healthcare appointment data
- API documentation through Swagger/OpenAPI

### Technologies Used

| Component | Technology | Version |
| :--- | :--- | :--- |
| Framework | Spring Boot | 3.2.x |
| Language | Java | 21 |
| Database | PostgreSQL | 16 |
| Build Tool | Maven | 3.9.6 |
| Testing | JUnit 5, Mockito | |

---

## Getting Started (Local Setup)

Follow these steps to get a local copy of the project up and running for development and testing.

### Prerequisites

You will need the following software installed on your machine:

- JDK 21 or newer
- Maven 3.9.6
- IntelliJ IDEA, VS Code with Java extensions, or another Java IDE
- A running PostgreSQL instance

### Installation and Run

1. Clone the repository:

   ```bash
   git clone <repository-url>
   cd dialink-backend
   ```

2. Configure the database:

   Ensure your PostgreSQL instance is running and update the values in `src/main/resources/application.properties` or `application.yml`:

   ```properties
   spring.datasource.url=jdbc:postgresql://localhost:5432/dialink
   spring.datasource.username=postgres
   spring.datasource.password=your-password
   spring.jpa.hibernate.ddl-auto=update
   ```

3. Build the project:

   ```bash
   mvn clean install
   ```

4. Run the application:

   ```bash
   mvn spring-boot:run
   ```

   Alternatively, run the packaged JAR:

   ```bash
   java -jar target/dialink-backend-0.0.1-SNAPSHOT.jar
   ```

The application will start on port `8080` by default unless configured otherwise.

---

## Configuration ⚙️

The application uses the `application.properties` or `application.yml` file located in `src/main/resources` for configuration.

| Property | Default Value | Description |
| :--- | :--- | :--- |
| `server.port` | `8080` | Port used by the backend. |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/dialink` | JDBC URL for the PostgreSQL database. |
| `spring.datasource.username` | `postgres` | Database username. |
| `spring.datasource.password` | `[secret]` | Database password. |
| `jwt.secret` | `[secret]` | Secret key used to sign JWT tokens. |

### Environment Variables

For production or containerized environments, these values should generally be supplied as environment variables.

| Environment Variable | Description |
| :--- | :--- |
| `DB_URL` | Overrides `spring.datasource.url` |
| `DB_USERNAME` | Overrides `spring.datasource.username` |
| `DB_PASSWORD` | Overrides `spring.datasource.password` |
| `JWT_SECRET` | Overrides `jwt.secret` |

---

## API Documentation and Endpoints 📑

The application exposes a RESTful API for the mobile client. Swagger/OpenAPI documentation is available once the app is running.

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/v1/auth/signup` | Register a new user |
| `POST` | `/api/v1/auth/login` | Authenticate a user and return a JWT |
| `GET` | `/api/v1/users` | Retrieve all users |
| `GET` | `/api/v1/users/{id}` | Get a user by ID |
| `POST` | `/api/v1/appointments` | Create a new appointment |
| `GET` | `/api/v1/appointments` | Get all appointments |
| `GET` | `/api/v1/appointments/user/{userId}` | Get appointments for a specific user |
| `PATCH` | `/api/v1/appointments/{id}/confirm` | Confirm an appointment |
| `DELETE` | `/api/v1/appointments/{id}` | Delete an appointment |

### Accessing API Documentation

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

---

## Testing 🧪

The project includes unit and integration tests for service and controller logic.

### Running Tests

```bash
mvn test
```

---

## Deployment 🚀

The standard deployment artifact is a Spring Boot JAR file.

1. Build the application:

   ```bash
   mvn clean install
   ```

2. Deploy the generated artifact from `target/` to your preferred server environment, such as AWS, Docker, or a VM.

### Containerization (Docker)

If Docker support is added later, you can build and run it as follows:

```bash
docker build -t dialink-backend .
docker run -p 8080:8080 dialink-backend
```

---

## Contributing

Please read `CONTRIBUTING.md` for details on the contribution workflow and pull request process.

## License

This project is licensed under the MIT License. See the `LICENSE.md` file for details.

## Contact

- Team Name: Dialink
- Project Link: <repository-url>
